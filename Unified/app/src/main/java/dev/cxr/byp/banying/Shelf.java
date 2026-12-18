package dev.cxr.byp.banying;
import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import android.util.Log;
public class Shelf extends Activity {
 // A separate, signature-protected picker keeps normal single-player launches unchanged.
 public static final class Pick extends Shelf {}
 boolean picking(){return this instanceof Pick;}
 void choose(android.net.Uri uri){
  runOnUiThread(()->{
   if(isFinishing()||isDestroyed()||!picking())return;
   if(uri!=null)setResult(RESULT_OK,new android.content.Intent().setDataAndType(uri,"video/*"));
   finish();
  });
 }
 WebView web; Link link;
 public void onCreate(Bundle b){
  super.onCreate(b);
  if(picking()&&!getPackageName().equals(getCallingPackage())){finish();return;}
  link=Link.shared(this);link.pool.execute(link::scan);
  if(link.key==null){finish();return;}
  web=new WebView(this);
  web.setBackgroundColor(0xff101622);
  setContentView(web);
  web.getSettings().setJavaScriptEnabled(true);
  web.getSettings().setDomStorageEnabled(true);
  web.getSettings().setAllowFileAccess(false);
  web.setWebViewClient(new WebViewClient(){public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest r){return link.route(Shelf.this,r);}public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}});
  web.setWebChromeClient(new WebChromeClient(){public boolean onConsoleMessage(ConsoleMessage m){Log.i("BanYing",m.message());return true;}});
  try(java.io.InputStream in=getAssets().open("index.html")){
   byte[] bytes=new byte[in.available()];new java.io.DataInputStream(in).readFully(bytes);
   web.loadDataWithBaseURL("http://127.0.0.1:38751/",new String(bytes,java.nio.charset.StandardCharsets.UTF_8).replace("__KEY__",link.key).replace("const picking=false;","const picking="+picking()+";"),"text/html","UTF-8",null);
  }catch(Exception e){throw new RuntimeException(e);}
 }
 public void onDestroy(){
  if(web!=null){web.stopLoading();web.destroy();web=null;}
  super.onDestroy();
 }
 public void onBackPressed(){ web.evaluateJavascript("back()",s->{if(!"true".equals(s))finish();}); }
}
