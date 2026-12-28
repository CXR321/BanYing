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
    File desktop=new File(context.getFilesDir(),"desktop.key");
    key=desktop.isFile()?new String(java.nio.file.Files.readAllBytes(desktop.toPath()),"UTF-8"):hex(java.nio.file.Files.readAllBytes(new File(context.getFilesDir(),"pair.p12").toPath()));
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
  byte[] payload=request("/danmaku?id="+id+"&force="+(force?1:0),false);
  String status=new JSONObject(new String(payload,"UTF-8")).optString("syncStatus","received");
  if(!"received".equals(status)){
   if(!f.exists())store(app,id,payload);
   if("denied".equals(status))return -3;
   if("offline".equals(status))return -4;
   if("cached".equals(status))return -2;
   return 0;
  }
  return store(app,id,payload);
 }
 final ExecutorService pool=Executors.newCachedThreadPool();
 final Set<SSLSocket> sockets=Collections.synchronizedSet(new HashSet<>());
 final Map<String,Uri> files=new ConcurrentHashMap<>();
 volatile SSLServerSocket server;
 volatile boolean closed;
 volatile SSLSocket control,stream;
 // One request can be in flight on the ordered TLS channel. Fair locking
 // gives a seek priority over another speculative fetch. Cache hits never wait on I/O.
 private final java.util.concurrent.locks.ReentrantLock wire=new java.util.concurrent.locks.ReentrantLock(true);
 private static final long PAGE=1048576L;
 // Shared by both readers. Reserve space for the player sample queue,
 // UI, subtitles and in-flight TLS pages even on a 256 MiB heap.
 private static final int CACHE_PAGES=(int)Math.max(16L,Math.min(48L,Runtime.getRuntime().maxMemory()/PAGE*3/16));
 private static final int AHEAD=CACHE_PAGES/3;
 private static final int REFILL=Math.max(2,AHEAD*3/8);
 private final android.util.LruCache<String,byte[]> pages=new android.util.LruCache<>(CACHE_PAGES);
 final class Window {
  final String id,prefix;
  final long length;
  volatile long cursor=-1;
  private long epoch;
  volatile boolean stopped;
  private long target;
  private boolean running;
  Window(String id,long size){this.id=id;length=size;prefix=id+":"+size+":";}
  synchronized void stop(){stopped=true;}
  byte[] read(long offset)throws Exception{
   long previous=cursor;
   synchronized(this){if(offset!=previous+PAGE)epoch++;cursor=offset;}
   byte[] buf=fetch(offset,false);
   synchronized(this){
    // Probe reads (header, index or first page after a seek) warm one page only.
    long ahead=previous>=0&&offset==previous+PAGE?AHEAD:1;
    if(offset!=previous+PAGE||previous<0||target-offset<=REFILL*PAGE)
     target=Math.min(length,offset+ahead*PAGE+1);
    if(!running&&!stopped&&offset+PAGE<target){
     running=true;
     pool.execute(this::fill);
    }
   }
   return buf;
  }
  private void fill(){
   long next=-1,seen=-1;
   try{
    while(!closed){
     synchronized(this){
      if(stopped){running=false;return;}
      if(seen!=epoch||next<=cursor){seen=epoch;next=cursor+PAGE;}
      if(next>=target){running=false;return;}
     }
     if(fetch(next,true)==null){next=-1;continue;}
     next+=PAGE;
    }
   }catch(Exception e){Log.w("BanYing","read ahead paused: "+e.getClass().getSimpleName());}
   synchronized(this){running=false;}
  }
  private byte[] fetch(long offset,boolean speculative)throws Exception{
   String key=prefix+offset;
   byte[] hit=pages.get(key);
   if(hit!=null)return hit;
   wire.lockInterruptibly();
   try{
    hit=pages.get(key);
    if(hit!=null)return hit;
    if(speculative&&(stopped||offset<=cursor||offset>cursor+AHEAD*PAGE))return null;
    for(int attempt=0;attempt<3;attempt++){
     if(!speculative)for(int wait=0;wait<60&&(stream==null||stream.isClosed());wait++)Thread.sleep(100);
     SSLSocket sock=stream;
     if(sock==null||sock.isClosed())throw new IOException("stream offline");
     try{
      long begin=android.os.SystemClock.elapsedRealtime();
      sock.getOutputStream().write((new JSONObject().put("id",id).put("offset",offset)+"\n").getBytes("UTF-8"));
      DataInputStream in=new DataInputStream(sock.getInputStream());
      int n=in.readInt();
      if(n<=0||n!=Math.min(PAGE,length-offset))throw new IOException("invalid range");
      byte[] buf=new byte[n];in.readFully(buf);
      if(stream==sock)pages.put(key,buf);
      long elapsed=android.os.SystemClock.elapsedRealtime()-begin;
      if(elapsed>250)Log.w("BanYing","slow block ms="+elapsed+" prefetch="+speculative);
      return buf;
     }catch(Exception e){
      sock.close();
      Log.w("BanYing","block interrupted at "+offset,e);
      if(speculative||attempt==2)throw e;
     }
    }
    throw new IOException("stream lost");
   }finally{wire.unlock();}
  }
 }
 String key;
 Link(Context a,String k){
 app=a;key=k;
 pool.execute(()->{
 try{
 scan();
 if(key==null)return;
 SSLContext ctx; if(new File(app.getFilesDir(),"desktop.key").isFile()){ctx=new dev.cxr.duo.Identity().getTls();}else{ KeyStore store=identity(app);
 char[] password="localstore".toCharArray();
 KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
 km.init(store,password);
 ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,null);}
 server=(SSLServerSocket)ctx.getServerSocketFactory().createServerSocket(38752);
 Log.i("BanYing","listening cacheMiB="+CACHE_PAGES+" aheadMiB="+AHEAD+" refillMiB="+REFILL);
 while(!closed){
 SSLSocket s=(SSLSocket)server.accept();
 if(sockets.size()>6){s.close();continue;}
 sockets.add(s);pool.execute(()->accept(s));
 }
 }catch(Exception e){closed=true;Log.e("BanYing","listen "+e);}
 });
 }
 final Map<Long,Long> ownedSizes=new ConcurrentHashMap<>();
 synchronized void scan(){
 try(android.database.Cursor c=app.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,new String[]{"_id","_display_name","_size","owner_package_name"},"relative_path=? AND is_pending=0",new String[]{DIR},null)){
 if(c!=null){files.clear();ownedSizes.clear();while(c.moveToNext()){
    long num=c.getLong(0);
    files.put(c.getString(1),ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,num));
    if(app.getPackageName().equals(c.getString(3)))ownedSizes.put(num,c.getLong(2));
   }}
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
 boolean media=hello.equals(key+" stream");
 if(!media&&!api&&!hello.equals(key+" file"))return;
 s.getOutputStream().write("{\"ready\":true}\n".getBytes());
 Log.i("BanYing",api?"api paired":media?"stream paired":"file paired");
 if(media){s.setTcpNoDelay(true);s.setSoTimeout(4500);pages.evictAll();stream=s;while(!closed&&stream==s&&!s.isClosed())Thread.sleep(500);return;}
 if(api){
 s.setSoTimeout(48000);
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
 finally{if(stream==s)stream=null;if(control==s)control=null;sockets.remove(s);try{s.close();}catch(Exception ignored){}}
 }
 synchronized byte[] request(String url,boolean post)throws Exception{
 SSLSocket s=control;if(s==null)throw new IOException();
 try{
 JSONObject m=new JSONObject().put("url",url).put("post",post);
 if(!url.startsWith("/img/")&&!url.startsWith("/state?pan=")&&!url.startsWith("/state?cast="))m.put("files",new JSONArray(files.keySet())).put("free",Environment.getExternalStorageDirectory().getUsableSpace());
 if(!url.startsWith("/img/")&&!url.startsWith("/state?pan=")&&!url.startsWith("/state?cast=")){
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
 synchronized void removeVideo(String id,String name)throws IOException{
  if(id==null||!id.matches("[a-f0-9]{8}")||name==null||
     !name.matches("(?i).+-"+id+" 原片[.](mp4|mkv|avi|mov|webm|m4v|ts|wmv|flv|m2ts|mts|mpg|mpeg|3gp|ogv)"))throw new IOException();
  Uri uri=files.get(name);
  if(uri==null)throw new IOException();
  ContentResolver cr=app.getContentResolver();
  try(android.database.Cursor row=cr.query(uri,new String[]{"_display_name","relative_path","owner_package_name","is_pending"},null,null,null)){
   if(row==null||!row.moveToFirst()||!name.equals(row.getString(0))||
      !DIR.equals(row.getString(1))||!app.getPackageName().equals(row.getString(2))||row.getInt(3)!=0)throw new IOException();
  }
  if(cr.delete(uri,null,null)!=1)throw new IOException();
  files.remove(name,uri);
 }
 WebResourceResponse route(Shelf app,WebResourceRequest r){
 String url=r.getUrl().getEncodedPath();
 if(url==null||r.isForMainFrame())return null; boolean image=url.startsWith("/img/");
 try{
 if(!"127.0.0.1".equals(r.getUrl().getHost()))throw new IOException();
 Uri query=r.getUrl();
 if(app.picking()&&url.startsWith("/pick-")){
  if(!"POST".equals(r.getMethod())||query.getPort()!=38751)throw new IOException();
  boolean auth=false;
  for(Map.Entry<String,String> h:r.getRequestHeaders().entrySet())
   if("x-shelf".equalsIgnoreCase(h.getKey())&&key.equals(h.getValue()))auth=true;
  if(!auth)throw new IOException();
  Uri media=null;
  if(url.equals("/pick-stream")){
   String id=query.getQueryParameter("id");
   long length=Long.parseLong(query.getQueryParameter("size"));
   if(stream==null||stream.isClosed()||length<1||id==null||!java.util.UUID.fromString(id).toString().equals(id))throw new IOException();
   media=Uri.parse("content://dev.cxr.byp.banying.progress/stream/"+id+"/"+length);
  }else if(url.equals("/pick-local")){
   Uri file=files.get(query.getQueryParameter("file"));
   if(file==null)throw new IOException();
   media=ContentUris.withAppendedId(Uri.parse("content://dev.cxr.byp.banying.progress/videos"),ContentUris.parseId(file));
  }else if(!url.equals("/pick-cancel"))throw new IOException();
  app.choose(media);
  return new WebResourceResponse("application/json","utf-8",new ByteArrayInputStream("{}".getBytes()));
 }
 if(app.picking()&&!image&&!url.equals("/sync")&&!url.equals("/list")&&!url.equals("/state"))throw new IOException();
 if(url.equals("/remove-local")){
  if(!"POST".equals(r.getMethod())||query.getPort()!=38751)throw new IOException();
  boolean authorized=false;
  for(Map.Entry<String,String> h:r.getRequestHeaders().entrySet())
   if(h.getKey().equalsIgnoreCase("x-shelf")&&key.equals(h.getValue()))authorized=true;
  if(!authorized)throw new IOException();
  removeVideo(query.getQueryParameter("id"),query.getQueryParameter("file"));
  return new WebResourceResponse("application/json","utf-8",new ByteArrayInputStream("{\"removed\":true}".getBytes("UTF-8")));
 }
 if(url.equals("/stream")){
  String id=query.getQueryParameter("id");
  long size=Long.parseLong(query.getQueryParameter("size"));
  if(stream==null||!id.matches("[0-9a-f-]{36}")||size<1)throw new IOException();
  Uri u=Uri.parse("content://dev.cxr.byp.banying.progress/stream/"+id+"/"+size);
  Intent cinema=new Intent(Intent.ACTION_VIEW).setClassName("dev.cxr.byp.banying","dev.cxr.arc.platform.LaunchActivity")
   .setDataAndType(u,"video/*").putExtra("id",id).putExtra("sec",Integer.parseInt(query.getQueryParameter("sec")));
  cinema.setClipData(ClipData.newRawUri("番映",u));
  cinema.putExtra("episodes",new JSONArray().put(new JSONArray().put(id).put(query.getQueryParameter("title")).put(cinema.getIntExtra("sec",0))).toString());
  app.startActivity(cinema);
  return new WebResourceResponse("application/json","utf-8",new ByteArrayInputStream("{}".getBytes()));
 }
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
  Intent cinema=new Intent(Intent.ACTION_VIEW).setClassName("dev.cxr.byp.banying","dev.cxr.arc.platform.LaunchActivity")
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
