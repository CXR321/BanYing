package dev.cxr.byp.banying
import org.junit.Test
import dev.cxr.duo.Room
import dev.cxr.duo.platform.LaunchActivity
class RoomCreditsTest {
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
    waitFor("typeof data!=='undefined' && data.some(g=>g.name==='CLANNAD')")
    js("detail(data.findIndex(g=>g.name==='CLANNAD'),1);document.querySelector('.castAction').click()")
    waitFor("!!document.getElementById('credits')")
    for(i in 1..40){if(js("document.querySelectorAll('.creditCard').length>0")=="true")break;Thread.sleep(300)}
    fun snap(tag:String){
     Thread.sleep(500)
     check(js("d.offsetHeight>=innerHeight*.9 && d.offsetWidth>=innerWidth*.9 && (document.getElementById('creditRows')||document.getElementById('peerCards')).clientHeight>260")=="true")
     android.util.Log.i("RoomCredits",tag+js("[side,picking,innerWidth,innerHeight,d.offsetWidth,d.offsetHeight,document.getElementById('creditRows')?.clientHeight,d.innerText.slice(0,85)]"))
     inst.runOnMainSync{
       val b=android.graphics.Bitmap.createBitmap(web.width,web.height,android.graphics.Bitmap.Config.ARGB_8888)
       val canvas=android.graphics.Canvas(b)
       canvas.translate(0f,-web.scrollY.toFloat())
       web.draw(canvas)
       java.io.File(ctx.getExternalFilesDir(null),"room-"+tag+".png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
       b.recycle()
     }
    }
    snap("cast")
    js("document.querySelector('.creditCard')?.click()")
    Thread.sleep(1600)
    snap("roles")
    js("showPeer({page:0,group:-1,filter:'',rows:[[1,'CLANNAD',22]]},1,'')")
    snap("peer")
   }finally{inst.runOnMainSync{host?.finish()};Thread.sleep(700);guest.close();room.close()}
 }
}
