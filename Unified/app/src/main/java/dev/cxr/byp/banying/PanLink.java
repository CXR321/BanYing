package dev.cxr.byp.banying;
import android.content.Context;
import java.nio.ByteBuffer;
import java.io.IOException;
public final class PanLink {
 public static byte[] fetch(Context ctx,String id,String name,int ms)throws Exception{
  if(!id.matches("[a-f0-9-]{36}")||!name.matches("index[.]json|[0-9a-f]{64}[.]png"))throw new IllegalArgumentException();
  Link link=Link.shared(ctx);
  String url="/state?pan="+name+"&id="+id;
  if(name.equals("index.json")){
   // Legacy bridges return the user's general /state here. Never relay that
   // response to a guest, even when the room has negotiated canvas support.
   byte[] meta=link.request(url+"&ms="+Math.max(0,ms),false);
   if(meta.length==0||meta.length>2000000)return new byte[0];
   org.json.JSONObject obj=new org.json.JSONObject(new String(meta,java.nio.charset.StandardCharsets.UTF_8));
   if(obj.optInt("version")!=1||obj.optJSONArray("shots")==null)return new byte[0];
   return new org.json.JSONObject().put("version",1).put("shots",obj.getJSONArray("shots"))
      .toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
  }
  // Release the PC control lock after each page. Media has its own socket.
  byte[] image=null;
  for(int at=0;image==null||at<image.length;){
   if(Thread.interrupted())throw new InterruptedException();
   byte[] part=link.request(url+"&part="+at,false);
   if(part.length<5||part.length>262148)throw new IOException("canvas page");
   int size=ByteBuffer.wrap(part).getInt();
   if(size<1||size>15000000)throw new IOException("canvas length");
   if(image==null){
    if(part.length<12||ByteBuffer.wrap(part).getLong(4)!=0x89504e470d0a1a0aL)throw new IOException("not PNG");
    image=new byte[size];
   }
   if(image.length!=size||part.length-4>size-at)throw new IOException("canvas changed");
   System.arraycopy(part,4,image,at,part.length-4);
   at+=part.length-4;
   if(at<size)Thread.sleep(6);
  }
  return image;
 }
}
