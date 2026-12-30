package dev.cxr.byp.banying
import org.junit.Test
import dev.cxr.duo.Room
import dev.cxr.duo.platform.LaunchActivity
class ParallelLibraryTest {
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
    waitFor("typeof cache!=='undefined' && online && hasBanying && cache.some(x=>x.banying?.anilist===2167)")
    if(js("shareEnabled")=="true"){
      waitFor("shelfCount>0 && shelfOnline && !shelfBusy")
      check(room.shelf.current.series.isNotEmpty())
      android.util.Log.i("ParallelLib","auto shared="+room.shelf.current.series.size)
    }else check(room.shelf.current.series.isEmpty())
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
    val byFile="g=>Object.fromEntries(g.episodes.flatMap(t=>t.versions.map(i=>[g.eps[i].id,[t.seen,t.headset,g.eps[i].sec]])))"
    val counts=js("("+byFile+")(data.find(g=>g.eps[0].anilist===2167))")
    val independent=js("progress(data.find(g=>g.eps[0].anilist===2167))")
    snap("independent")
    js("search();$('query').value='魂环';find('魂环');$('query').blur()")
    waitFor("document.getElementById('res').innerText.includes('魂环')")
    snap("spirit-search")
    js("d.close();detail(data.findIndex(g=>g.name==='魂环'),0)")
    waitFor("document.querySelectorAll('.episodeGrid button').length>=7")
    snap("spirit-detail")
    js("d.close()")
    check(js("document.querySelector('header').scrollWidth<=innerWidth+2")=="true")
    js("detail(data.findIndex(g=>g.eps[0].anilist===2167),0)")
    snap("by-episodes")
    js("d.close();navigateTab(1)")
    waitFor("!independentMode && data.some(g=>g.name==='CLANNAD')")
    val original=js("progress(data.find(g=>g.name==='CLANNAD'))")
    android.util.Log.i("ParallelLib","CLANNAD original=$original independent=$independent")
    check(original==independent)
    check(js("(()=>{const a="+counts+",b=("+byFile+")(data.find(g=>g.name==='CLANNAD'));return Object.keys(a).length>=22&&Object.keys(a).every(k=>JSON.stringify(a[k])===JSON.stringify(b[k]))})()")=="true")
   }finally{inst.runOnMainSync{host?.finish()};Thread.sleep(700);guest.close();room.close()}
 }
}
