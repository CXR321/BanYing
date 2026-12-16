package dev.cxr.byp.banying;
import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.*;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.json.*;
class Link {
 static final String DIR="Download/番映/";
 final Context app;
 static Link instance;
 static String hex(byte[] data)throws Exception{
  StringBuilder b=new StringBuilder();
  for(byte x:MessageDigest.getInstance("SHA-256").digest(data))b.append(String.format(Locale.ROOT,"%02x",x&255));
  return b.toString();
 }
 static KeyStore identity(Context context)throws Exception{
  KeyStore store=KeyStore.getInstance("PKCS12");
  try(InputStream in=context.openFileInput("pair.p12")){store.load(in,"localstore".toCharArray());}
  return store;
 }
 static String fingerprint(Context context)throws Exception{
  KeyStore store=identity(context);
  return hex(store.getCertificate(store.aliases().nextElement()).getEncoded());
 }
 static synchronized Link shared(Context context){
  if(instance==null||instance.closed){
   String key=null;
   try{
    key=hex(java.nio.file.Files.readAllBytes(new File(context.getFilesDir(),"pair.p12").toPath()));
   }catch(Exception ignored){}
   instance=new Link(context.getApplicationContext(),key);
  }
  return instance;
 }
 static synchronized int store(Context context,String id,byte[] bytes)throws Exception{
  if(!id.matches("[a-f0-9]{8}")||bytes.length>15000000)throw new IOException();
  JSONObject json=new JSONObject(new String(bytes,"UTF-8"));
  if(!json.has("rows"))return 0;
  int n=json.getJSONArray("rows").length();
  if(json.getInt("version")!=1||n==0)return 0;
  File dest=new File(context.getFilesDir(),id+".dm.json");
  File temp=new File(context.getFilesDir(),id+".tmp");
  try(FileOutputStream out=new FileOutputStream(temp)){out.write(bytes);}
  if(!temp.renameTo(dest))throw new IOException();
  Log.i("BanYing","comments "+id+" "+n);
  return n;
 }
 int sync(String id,boolean force)throws Exception{
  File f=new File(app.getFilesDir(),id+".dm.json");
  if(!force&&f.exists()&&System.currentTimeMillis()-f.lastModified()<3600000)return -2;
  for(int i=0;i<65&&control==null;i++)Thread.sleep(100);
  if(control==null)return -1;
  return store(app,id,request("/danmaku?id="+id+"&force="+(force?1:0),false));
 }
 final ExecutorService pool=Executors.newCachedThreadPool();
 final Set<SSLSocket> sockets=Collections.synchronizedSet(new HashSet<>());
 final Map<String,Uri> files=new ConcurrentHashMap<>();
 volatile SSLServerSocket server;
 volatile boolean closed;
 volatile SSLSocket control;
 String key;
 Link(Context a,String k){
 app=a;key=k;
 pool.execute(()->{
 try{
 scan();
 if(key==null)return;
 KeyStore store=identity(app);
 char[] password="localstore".toCharArray();
 KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
 km.init(store,password);
 SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,null);
 server=(SSLServerSocket)ctx.getServerSocketFactory().createServerSocket(38752);
 Log.i("BanYing","listening");
 while(!closed){
 SSLSocket s=(SSLSocket)server.accept();
 if(sockets.size()>6){s.close();continue;}
 sockets.add(s);pool.execute(()->accept(s));
 }
 }catch(Exception e){closed=true;Log.e("BanYing","listen "+e);}
 });
 }
 void scan(){
 try(android.database.Cursor c=app.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,new String[]{"_id","_display_name"},"relative_path=? AND is_pending=0",new String[]{DIR},null)){
 if(c!=null){files.clear();while(c.moveToNext())files.put(c.getString(1),ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,c.getLong(0)));}
 }catch(Exception e){Log.e("BanYing","scan "+e);}
 }
 void close(){closed=true;try{if(server!=null)server.close();for(SSLSocket s:sockets.toArray(new SSLSocket[0]))s.close();}catch(Exception ignored){}pool.shutdownNow();}
 static String line(InputStream in)throws Exception{
 ByteArrayOutputStream b=new ByteArrayOutputStream();
 while(b.size()<4096){int n=in.read();if(n<0)throw new EOFException();if(n==10)return b.toString("UTF-8");b.write(n);}
 throw new IOException();
 }
 void accept(SSLSocket s){
 try{
 s.setSoTimeout(5000);
 InputStream in=new BufferedInputStream(s.getInputStream());
 String hello=line(in);
 boolean api=hello.equals(key+" api");
 if(!api&&!hello.equals(key+" file"))return;
 s.getOutputStream().write("{\"ready\":true}\n".getBytes());
 Log.i("BanYing",api?"api paired":"file paired");
 if(api){
 s.setSoTimeout(30000);
 control=s;
 while(!closed&&control==s){request("ping",false);Thread.sleep(5000);}
 }else{
 while(!closed){
 s.setSoTimeout(0);JSONObject m=new JSONObject(line(in));s.setSoTimeout(30000);
 receive(in,m.getString("name"),m.getLong("size"));
 s.getOutputStream().write("{\"ok\":true}\n".getBytes());
 }
 }
 }catch(Exception e){Log.i("BanYing","disconnect "+e);}
 finally{if(control==s)control=null;sockets.remove(s);try{s.close();}catch(Exception ignored){}}
 }
 synchronized byte[] request(String url,boolean post)throws Exception{
 SSLSocket s=control;if(s==null)throw new IOException();
 try{
 JSONObject m=new JSONObject().put("url",url).put("post",post);
 if(!url.startsWith("/img/"))m.put("files",new JSONArray(files.keySet())).put("free",Environment.getExternalStorageDirectory().getUsableSpace());
 if(!url.startsWith("/img/")){
 JSONObject records=new JSONObject();
 for(Map.Entry<String,?> entry:app.getSharedPreferences("history",0).getAll().entrySet())records.put(entry.getKey(),new JSONObject((String)entry.getValue()));
 m.put("progress",records);
 }
 s.getOutputStream().write((m.toString()+"\n").getBytes("UTF-8"));
 DataInputStream in=new DataInputStream(s.getInputStream());int len=in.readInt();
 if(len<0||len>16000000)throw new IOException();
 byte[] b=new byte[len];in.readFully(b);
 if(url.equals("ping")&&len>0)Watch.received(app,new JSONObject(new String(b,"UTF-8")),m.getJSONObject("progress"));
 return b;
 }catch(Exception e){s.close();throw e;}
 }
 void receive(InputStream in,String name,long size)throws Exception{
 if(name.contains("/")||name.contains("\\")||name.startsWith(".")||size<1||size>Environment.getExternalStorageDirectory().getUsableSpace()-50000000)throw new IOException();
 if(name.matches("[a-f0-9]{8}[.]dm[.]json")){
  if(size>15000000)throw new IOException();
  byte[] bytes=new byte[(int)size];new DataInputStream(in).readFully(bytes);
  if(store(app,name.substring(0,8),bytes)==0)throw new IOException();
  return;
 }
 ContentResolver cr=app.getContentResolver();ContentValues v=new ContentValues();
 v.put("_display_name",name);v.put("relative_path",DIR);v.put("is_pending",1);
 String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT));
 v.put("mime_type",mime==null?"application/octet-stream":mime);
 Uri uri=cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
 try{
 try(OutputStream out=cr.openOutputStream(uri)){
 byte[] buf=new byte[262144];
 while(size>0){int n=in.read(buf,0,(int)Math.min(size,buf.length));if(n<0)throw new EOFException();out.write(buf,0,n);size-=n;}
 }
 v.clear();v.put("is_pending",0);if(cr.update(uri,v,null,null)!=1)throw new IOException();
 files.put(name,uri);Log.i("BanYing","download complete");
 }catch(Exception e){cr.delete(uri,null,null);throw e;}
 }
 WebResourceResponse route(Shelf app,WebResourceRequest r){
 String url=r.getUrl().getEncodedPath();
 if(url==null||r.isForMainFrame())return null; boolean image=url.startsWith("/img/");
 try{
 if(!"http".equals(r.getUrl().getScheme())||r.getUrl().getPort()!=38751||!"127.0.0.1".equals(r.getUrl().getHost()))throw new IOException();
 Uri query=r.getUrl();
 if(url.equals("/arc")){
  Uri file=files.get(query.getQueryParameter("file"));if(file==null)throw new IOException();
  JSONArray rows=new JSONArray(query.getQueryParameter("episodes"));
  ClipData clips=null;
  JSONArray meta=new JSONArray();
  int current=-1;
  for(int i=0;i<rows.length()&&i<75;i++){
   JSONArray row=rows.getJSONArray(i);
   Uri u=files.get(row.getString(0));if(u==null)continue;
   if(file.equals(u))current=meta.length();
   if(clips==null)clips=ClipData.newRawUri("番映",u);else clips.addItem(new ClipData.Item(u));
   meta.put(new JSONArray().put(row.getString(1)).put(row.getString(2)).put(row.getInt(3)));
  }
  if(current<0)throw new IOException();
  Intent cinema=new Intent(Intent.ACTION_VIEW).setClassName("dev.cxr.byp.arc","dev.cxr.byp.arc.platform.LaunchActivity")
   .setDataAndType(file,"video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
   .putExtra("episodes",meta.toString()).putExtra("current",current)
   .putExtra("id",query.getQueryParameter("id")).putExtra("sec",Integer.parseInt(query.getQueryParameter("sec")));
  cinema.setClipData(clips);
  app.startActivity(cinema);
  return new WebResourceResponse("application/json","utf-8",new ByteArrayInputStream("{}".getBytes("UTF-8")));
 }else if(url.equals("/watch")){
 Uri file=files.get(query.getQueryParameter("file"));if(file==null)throw new IOException();
 app.startActivity(new Intent(app,Watch.class).setData(file).putExtra("id",query.getQueryParameter("id")).putExtra("sec",Integer.parseInt(query.getQueryParameter("sec"))));
 url="/state";
 }else if(url.equals("/play")){
 Uri file=files.get(r.getUrl().getQueryParameter("file"));if(file==null)throw new IOException();
 app.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(file,"video/*").setPackage("com.picoxr.videoplayer").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
 url="/state";
 }else if(url.equals("/sync"))scan();
 if(!image&&r.getUrl().getEncodedQuery()!=null)url+="?"+r.getUrl().getEncodedQuery();
 byte[] b=request(url,r.getMethod().equals("POST"));if(b.length==0)throw new IOException();
 return new WebResourceResponse(image?"image/jpeg":"application/json","utf-8",new ByteArrayInputStream(b));
 }catch(Exception e){return new WebResourceResponse("text/plain","utf-8",503,"Offline",null,new ByteArrayInputStream(new byte[0]));}
 }
}


