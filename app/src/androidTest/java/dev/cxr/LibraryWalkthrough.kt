package dev.cxr.byp.banying
import org.junit.Test
import dev.cxr.duo.Room
import dev.cxr.duo.platform.LaunchActivity
class LibraryWalkthrough {
 @Test fun room(){
   val inst=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
   val ctx=inst.targetContext
   val solo=androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("mode")=="solo"
   val room=if(solo)null else Room(ctx,true).listen()
   val guest=if(solo)null else Room(ctx)
   var host:android.app.Activity?=null
   try{
    if(room!=null){guest!!.join(room.invite);Thread.sleep(500);Room.active=room}
    val h=inst.startActivitySync(android.content.Intent(ctx,if(solo)Home::class.java else LaunchActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    host=h
    val web=if(h is LaunchActivity){
      for(i in 1..100){if(h.sideLibrary!=null)break;Thread.sleep(100)}
      checkNotNull(h.sideLibrary).web
    }else{
      val field=Home::class.java.getDeclaredField("library").apply{isAccessible=true}
      (field.get(h) as LibraryWindow).web
    }
   fun js(s:String):String{
     val response=java.util.concurrent.CompletableFuture<String>()
     inst.runOnMainSync{web.evaluateJavascript(s){response.complete(it?:"")}}
     return response.get(4,java.util.concurrent.TimeUnit.SECONDS)
   }
   fun waitFor(s:String){
     for(n in 1..90){if(js(s)=="true")return;Thread.sleep(300)}
     error(s+" "+js("document.querySelector('dialog')?.innerText.slice(0,140)"))
   }
    waitFor("typeof cache!=='undefined' && online && hasBanying && cache.some(x=>x.banying?.anilist===2167)")
    js("navigateTab(6)")
    waitFor("independentMode && data.some(g=>g.eps[0].anilist===2167)")
    fun snap(tag:String){
     Thread.sleep(500)
     android.util.Log.i("ParallelLib",tag+js("[side,picking,innerWidth,innerHeight,data.length,document.querySelector('header').scrollWidth]"))
     inst.runOnMainSync{
       val b=android.graphics.Bitmap.createBitmap(web.width,web.height,android.graphics.Bitmap.Config.ARGB_8888)
       val canvas=android.graphics.Canvas(b)
       canvas.translate(0f,-web.scrollY.toFloat())
       web.draw(canvas)
       java.io.File(ctx.getExternalFilesDir(null),"room-"+tag+".png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
       b.recycle()
     }
    }
    val prefix=if(solo)"solo" else "duo"
    js("navigateTab(1)")
    snap(prefix+"-old")
    js("document.querySelectorAll('header nav button')[2].click()")
    waitFor("independentMode && data.length>0")
    Thread.sleep(700)
    snap(prefix+"-new")
    Thread.sleep(9000)
    js("search();$('query').value='Sangatsu';find('Sangatsu');$('query').blur()")
    snap(prefix+"-search")
    js("d.close();detail(data.findIndex(g=>g.eps[0].anilist===98478),0)")
    waitFor("d.open && $('selectedSource').innerText.includes('23')")
    snap(prefix+"-season")
    js("d.close();detail(data.findIndex(g=>g.eps[0].anilist===2167),0);$('epPages').lastChild.click()")
    snap(prefix+"-sp")
    js("d.close();navigateTab(5)")
    snap(prefix+"-calendar")
    js("navigateTab(1)")
   }finally{inst.runOnMainSync{host?.finish()};Thread.sleep(700);guest?.close();room?.close()}
 }
}
