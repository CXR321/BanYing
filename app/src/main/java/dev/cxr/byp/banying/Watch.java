package dev.cxr.byp.banying;
import android.app.*;
import android.app.job.*;
import android.os.*;
import android.widget.*;
import android.net.Uri;
import android.content.*;
import android.view.*;
import org.json.*;
public class Watch extends Activity {
 public static class Setup extends ContentProvider {
  public boolean onCreate(){return true;}
  private void check(){if(Binder.getCallingUid()!=2000)throw new SecurityException();}
  public String getType(Uri u){return "application/octet-stream";}
  public ParcelFileDescriptor openFile(Uri u,String mode)throws java.io.FileNotFoundException{
   check();
   if(!mode.equals("w")||!"/pair".equals(u.getPath()))throw new java.io.FileNotFoundException();
   return ParcelFileDescriptor.open(new java.io.File(getContext().getFilesDir(),"pair.p12"),
    ParcelFileDescriptor.MODE_WRITE_ONLY|ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_TRUNCATE);
  }
  public android.database.Cursor query(Uri u,String[] p,String s,String[] a,String o){
   check();
   android.database.MatrixCursor result=new android.database.MatrixCursor(new String[]{"fingerprint"});
   try{result.addRow(new Object[]{Link.fingerprint(getContext())});}catch(Exception e){android.util.Log.w("BanYing","pair bytes="+new java.io.File(getContext().getFilesDir(),"pair.p12").length(),e);}
   return result;
  }
  public Uri insert(Uri u,ContentValues v){return null;}
  public int delete(Uri u,String s,String[] a){return 0;}
  public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
 }
 public static class Playback extends Service {
  private final Binder connection=new Binder();
  @Override public IBinder onBind(Intent intent){Link.shared(this);return connection;}
 }
 public static class Folder extends Activity {
  @Override public void onCreate(Bundle b){
   super.onCreate(b);
   if(!getIntent().getBooleanExtra("browse",false)){setResult(RESULT_OK);finish();return;}
   if(b!=null)return;
   Uri initial=android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Download/番映");
   Intent open=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE)
    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,initial);
   try{startActivityForResult(open,1);}catch(ActivityNotFoundException ex){finish();}
  }
  @Override protected void onActivityResult(int code,int result,Intent data){
   super.onActivityResult(code,result,data);
   Intent player=new Intent().setClassName("dev.cxr.byp.banying","dev.cxr.arc.platform.LaunchActivity")
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION);
   if(result==RESULT_OK&&data!=null){
    ClipData clips=data.getClipData();
    Uri first=data.getData();
    if(clips!=null&&clips.getItemCount()>0){first=clips.getItemAt(0).getUri();player.setClipData(clips);}
    if(first!=null&&"content".equals(first.getScheme()))player.setDataAndType(first,"video/*");
   }
   try{startActivity(player);}finally{finishAndRemoveTask();}
  }
 }
 public static class Progress extends ContentProvider {
  public boolean onCreate(){Link.shared(getContext());return true;}
  private android.database.Cursor videos(Long id){
   long token=Binder.clearCallingIdentity();
   try{
    android.database.MatrixCursor out=new android.database.MatrixCursor(new String[]{"_id","_display_name","_size","mime_type"});
    String where="relative_path=? AND is_pending=0 AND mime_type LIKE 'video/%'";
    if(id!=null)where+=" AND _id="+id;
    try(android.database.Cursor c=getContext().getContentResolver().query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
       out.getColumnNames(),where,new String[]{Link.DIR},"date_added DESC")){
     if(c!=null)while(c.moveToNext())out.addRow(new Object[]{c.getLong(0),c.getString(1),c.getLong(2),c.getString(3)});
    }
    return out;
   }finally{Binder.restoreCallingIdentity(token);}
  }
  public String getType(Uri u){return "video/*";}
  public android.database.Cursor query(Uri u,String[] p,String s,String[] a,String o){
   if(u.getPath().matches("/stream/[a-f0-9-]{36}/[0-9]+")){
    android.database.MatrixCursor c=new android.database.MatrixCursor(new String[]{"_display_name","_size"});
    c.addRow(new Object[]{"串流-"+u.getPathSegments().get(1).substring(0,8)+" 原片.mp4",Long.parseLong(u.getLastPathSegment())});return c;
   }
   if(u.getPath().matches("/history/[a-f0-9]{8}(:test)?")){
    android.database.MatrixCursor out=new android.database.MatrixCursor(new String[]{"sec","at"});
    JSONObject r=latest(getContext(),u.getLastPathSegment());
    if(r!=null)out.addRow(new Object[]{r.optInt("sec")>=r.optInt("total")?0:r.optInt("sec"),r.optLong("at")});
    return out;
   }
   if(u.getPath().matches("/sync/[a-f0-9]{8}")){
    android.database.MatrixCursor out=new android.database.MatrixCursor(new String[]{"count"});
    long token=Binder.clearCallingIdentity();
    try{out.addRow(new Object[]{Link.shared(getContext()).sync(u.getLastPathSegment(),"1".equals(u.getQueryParameter("force")))});}
    catch(Exception e){android.util.Log.w("BanYing","refresh",e);out.addRow(new Object[]{-1});}
    finally{Binder.restoreCallingIdentity(token);}
    return out;
   }
   if("/videos".equals(u.getPath()))return videos(null);
   if(u.getPath().matches("/videos/[0-9]+"))return videos(ContentUris.parseId(u));
   return null;
  }
  public ParcelFileDescriptor openFile(Uri u,String mode)throws java.io.FileNotFoundException{
   if("r".equals(mode)&&u.getPath().matches("/stream/[a-f0-9-]{36}/[0-9]+")){
    long token=Binder.clearCallingIdentity();
    HandlerThread thread=new HandlerThread("CinemaStream");
    try{
     Link link=Link.shared(getContext());
     String id=u.getPathSegments().get(1);
     long length=Long.parseLong(u.getLastPathSegment());
     Link.Window window=link.new Window(id,length);
     thread.start();
     return getContext().getSystemService(android.os.storage.StorageManager.class).openProxyFileDescriptor(
      ParcelFileDescriptor.MODE_READ_ONLY,new ProxyFileDescriptorCallback(){
       byte[] bytes=new byte[0];long start=0;
       public long onGetSize(){return length;}
       public int onRead(long off,int count,byte[] out)throws android.system.ErrnoException{
        if(off>=length)return 0;
        try{
         int read=0;
         while(read<count && off<length){
          if(off<start||off>=start+bytes.length){
           long base=off/1048576*1048576;
           bytes=window.read(base);start=base;
          }
          int at=(int)(off-start),n=Math.min(count-read,bytes.length-at);
          if(n<=0)throw new java.io.IOException("short source");
          System.arraycopy(bytes,at,out,read,n);read+=n;off+=n;
         }
         return read;
        }catch(Exception e){android.util.Log.e("BanYing","stream read "+off,e);throw new android.system.ErrnoException("stream",android.system.OsConstants.EIO,e);}
       }
       public void onRelease(){window.stop();thread.quitSafely();}
      },new Handler(thread.getLooper()));
    }catch(Exception e){thread.quitSafely();throw new java.io.FileNotFoundException(e.toString());}
    finally{Binder.restoreCallingIdentity(token);}
   }
   if("r".equals(mode)&&u.getPath().matches("/dm/[a-f0-9]{8}"))
    return ParcelFileDescriptor.open(new java.io.File(getContext().getFilesDir(),u.getLastPathSegment()+".dm.json"),ParcelFileDescriptor.MODE_READ_ONLY);
   if(!"r".equals(mode)||!u.getPath().matches("/videos/[0-9]+"))throw new java.io.FileNotFoundException();
   long id=ContentUris.parseId(u);
   try(android.database.Cursor c=videos(id)){if(!c.moveToFirst())throw new java.io.FileNotFoundException();}
   long token=Binder.clearCallingIdentity();
   try{return getContext().getContentResolver().openFileDescriptor(ContentUris.withAppendedId(
      android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,id),"r");}
   finally{Binder.restoreCallingIdentity(token);}
  }
  public Uri insert(Uri u,ContentValues v){return null;}
  public int delete(Uri u,String s,String[] a){return 0;}
  public int update(Uri u,ContentValues v,String s,String[] a){
   if(!"/history".equals(u.getPath()))return 0;
   long token=Binder.clearCallingIdentity();
   try{mark(getContext(),v.getAsString("id"),v.getAsInteger("sec"),v.getAsInteger("total"));return 1;}
   catch(Exception e){android.util.Log.w("BanYing","Invalid playback progress",e);return 0;}
   finally{Binder.restoreCallingIdentity(token);}
  }
 }
 VideoView video;
 String id;
 boolean ready,ended;
 int start,lastSaved=-1;
 final Handler handler=new Handler(Looper.getMainLooper());
 final Runnable tick=new Runnable(){public void run(){save();handler.postDelayed(this,5000);}};
 static final int SYNC=38752;
 static String key(String id){return id.substring(0,8)+(id.endsWith(":test")?":test":"");}
 public static JSONObject latest(Context c,String id){
  JSONObject best=null;
  for(String store:new String[]{"history","desktop"}){
   for(java.util.Map.Entry<String,?> e:c.getSharedPreferences(store,0).getAll().entrySet()){
    if(!key(e.getKey()).equals(key(id)))continue;
    try{
     JSONObject r=new JSONObject((String)e.getValue());
     if(best==null||r.getLong("at")>best.getLong("at"))best=r;
    }catch(Exception ignored){}
   }
  }
  return best;
 }
 static synchronized void received(Context c,JSONObject reply,JSONObject sent)throws Exception{
  SharedPreferences sync=c.getSharedPreferences("sync",0);
  long offset=reply.getLong("now")-System.currentTimeMillis();
  if(Math.abs(offset-sync.getLong("offset",0))>1500)sync.edit().putLong("offset",offset).apply();
  JSONObject remote=reply.getJSONObject("latest");
  SharedPreferences desktop=c.getSharedPreferences("desktop",0);
  for(java.util.Iterator<String> it=remote.keys();it.hasNext();){
   String id=it.next(),value=remote.getJSONObject(id).toString();
   if(!value.equals(desktop.getString(id,"")))desktop.edit().putString(id,value).apply();
  }
  for(java.util.Map.Entry<String,?> e:c.getSharedPreferences("history",0).getAll().entrySet()){
   JSONObject r=sent.optJSONObject(e.getKey());
   if(r==null||r.optLong("at")!=new JSONObject((String)e.getValue()).optLong("at"))return;
  }
  if(sync.getBoolean("pending",false)){
   sync.edit().putBoolean("pending",false).apply();
   c.getSystemService(JobScheduler.class).cancel(SYNC);
   android.util.Log.i("BanYing","history synced");
  }
 }
 public static class Retry extends JobService{
  final Handler timer=new Handler(Looper.getMainLooper());
  public boolean onStartJob(JobParameters p){
   if(!getSharedPreferences("sync",0).getBoolean("pending",false))return false;
   Link.shared(this);
   timer.postDelayed(()->jobFinished(p,getSharedPreferences("sync",0).getBoolean("pending",false)),25000);
   return true;
  }
  public boolean onStopJob(JobParameters p){timer.removeCallbacksAndMessages(null);return getSharedPreferences("sync",0).getBoolean("pending",false);}
 }
 static synchronized void mark(Context c,String id,int sec,int total)throws Exception{
  if(total<=0||sec<0||sec>total||id==null||!id.matches("([a-f0-9]{8}|[a-f0-9-]{36})(:test)?"))throw new IllegalArgumentException();
  Link.shared(c);
  SharedPreferences sync=c.getSharedPreferences("sync",0);
  JSONObject r=new JSONObject().put("at",System.currentTimeMillis()+sync.getLong("offset",0)).put("sec",sec).put("total",total);
  c.getSharedPreferences("history",0).edit().putString(id,r.toString()).apply();
  sync.edit().putBoolean("pending",true).apply();
  JobScheduler queue=c.getSystemService(JobScheduler.class);
  if(queue.getPendingJob(SYNC)==null)queue.schedule(new JobInfo.Builder(SYNC,new ComponentName(c,Retry.class))
    .setMinimumLatency(15000).setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
 }
 void save(){
  if(!ready||ended||video.getDuration()<=0)return;
  int sec=video.getCurrentPosition()/1000;
  if(sec<1||sec==lastSaved)return;
  try{mark(this,id,sec,(video.getDuration()+999)/1000);lastSaved=sec;}catch(Exception ignored){}
 }
 public void onCreate(Bundle b){
  super.onCreate(b);
  id=getIntent().getStringExtra("id");
  start=getIntent().getIntExtra("sec",0);
  video=new VideoView(this);
  FrameLayout layout=new FrameLayout(this);
  layout.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));setContentView(layout);
  MediaController controls=new MediaController(this);video.setMediaController(controls);
  video.setOnPreparedListener(mp->{ready=true;if(start>0&&start*1000<mp.getDuration())video.seekTo(start*1000);video.start();controls.show(2500);});
  video.setOnCompletionListener(mp->{ended=true;int n=(mp.getDuration()+999)/1000;try{mark(this,id,n,n);}catch(Exception ignored){}finish();});
  video.setOnErrorListener((mp,w,e)->{ended=true;Toast.makeText(this,"无法播放，请使用原生影院",Toast.LENGTH_LONG).show();finish();return true;});
  video.setVideoURI(getIntent().getData());
 }
 protected void onResume(){super.onResume();handler.postDelayed(tick,5000);}
 protected void onPause(){handler.removeCallbacks(tick);save();video.pause();super.onPause();}
}
