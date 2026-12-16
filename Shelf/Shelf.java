package dev.cxr.byp.banying;
import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import android.util.Log;
public class Shelf extends Activity {
 WebView web; Link link;
 public void onCreate(Bundle b){
  super.onCreate(b);
  link=Link.shared(this);link.pool.execute(link::scan);
  if(link.key==null){
   android.widget.TextView hint=new android.widget.TextView(this);
   hint.setText("首次使用，请在电脑上运行 Setup.cmd 完成配对。");
   hint.setGravity(android.view.Gravity.CENTER);hint.setTextSize(24);setContentView(hint);return;
  }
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
   web.loadDataWithBaseURL("http://127.0.0.1:38751/",new String(bytes,java.nio.charset.StandardCharsets.UTF_8),"text/html","UTF-8",null);
  }catch(Exception e){throw new RuntimeException(e);}
 }
 public void onBackPressed(){ if(web==null){finish();return;}web.evaluateJavascript("back()",s->{if(!"true".equals(s))finish();}); }
}

