package dev.cxr.byp.banying
import org.junit.Test
import dev.cxr.duo.Room
import dev.cxr.duo.platform.LaunchActivity
class FilmWindowTest {
 @Test fun room(){
   val inst=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
   val ctx=inst.targetContext
   val room=Room(ctx,true).listen()
   val guest=Room(ctx)
   var host:LaunchActivity?=null
   try{
    guest.join(room.invite)
    Thread.sleep(500)
    Room.active=room
    val h=inst.startActivitySync(android.content.Intent(ctx,LaunchActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as LaunchActivity
    host=h
    for(i in 1..100){if(h.sideLibrary!=null)break;Thread.sleep(100)}
    val web=checkNotNull(h.sideLibrary).web
   fun js(s:String):String{
     val response=java.util.concurrent.CompletableFuture<String>()
     inst.runOnMainSync{web.evaluateJavascript(s){response.complete(it?:"")}}
     return response.get(4,java.util.concurrent.TimeUnit.SECONDS)
   }
   fun waitFor(s:String){
     for(n in 1..90){if(js(s)=="true")return;Thread.sleep(300)}
     error(s+" "+js("document.querySelector('dialog')?.innerText.slice(0,140)"))
   }
    waitFor("typeof navigateTab==='function'")
    val rows=(0..39).map{i->dev.cxr.duo.SharedShelf.Series("Series$i",(0..34).map{dev.cxr.duo.SharedShelf.Episode("第 $it 话","$it","")})}
    guest.replaceShelf(rows)
    android.util.Log.i("FilmCheck","window=${h.sideLibrary?.mover?.window} size=${web.width} x ${web.height}")
    check(h.sideLibrary?.mover?.window==true)
    inst.runOnMainSync{h.command?.invoke("list")}
    Thread.sleep(1300)
    check(h.sideLibrary?.mover?.window==false)
    inst.runOnMainSync{h.command?.invoke("list")}
    Thread.sleep(1500)
    check(h.sideLibrary?.mover?.window==true&&room.connected)
    inst.runOnMainSync{check(web.isHardwareAccelerated && web.layerType!=android.view.View.LAYER_TYPE_SOFTWARE)}
    js("navigateTab(7)")
    waitFor("peerView?.rows?.length>=16")
    repeat(6){js("scrollTo(0,document.body.scrollHeight)");Thread.sleep(450)}
    android.util.Log.i("FilmCheck",js("[peerView.rows.length,document.body.innerText.slice(-90)]"))
    waitFor("peerView.rows.length===40")
    js("peerPick(33)")
    waitFor("peerView?.group===33")
    repeat(6){js("scrollTo(0,document.body.scrollHeight)");Thread.sleep(450)}
    waitFor("peerView.rows.length===35")
    js("peerBack()")
    waitFor("peerView.rows.length===40")
    js("navigateTab(1);data=[{name:'Test',key:'123',sel:0,eps:[{id:'test1',ep:'first'},{id:'test2',ep:'second'}]}];setPlaying('test2')")
    waitFor("document.getElementById('playingStrip')?.innerText.includes('second')")
    js("playingDetail()")
    waitFor("d.open")
    android.util.Log.i("FilmCheck","window, grid, episodes and now-playing passed")
   }finally{inst.runOnMainSync{host?.finish()};Thread.sleep(700);guest.close();room.close()}
 }
}
