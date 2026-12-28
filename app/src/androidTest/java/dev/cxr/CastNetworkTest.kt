package dev.cxr.byp.banying
import org.junit.Test
import dev.cxr.byp.banying.CastLookup

class CastNetworkTest {
 @Test fun cast(){
   val ctx=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
   val link=dev.cxr.byp.banying.Link.shared(ctx)
   for(i in 1..48){if(link.control!=null)break;Thread.sleep(250)}
   val page=CastLookup.query(ctx,"search","Princess Principal",1).getJSONObject("Page").getJSONArray("media")
   val cast=CastLookup.query(ctx,"cast",page.getJSONObject(0).getString("id"),1).getJSONObject("Media").getJSONObject("characters").getJSONArray("edges")
   check(cast.length()>0)
   val actor=cast.getJSONObject(0).getJSONArray("voiceActors").getJSONObject(0).getString("id")
   val roles=CastLookup.query(ctx,"staff",actor,1).getJSONObject("Staff").getJSONObject("characterMedia").getJSONArray("edges")
   check(roles.length()>0)
 }
 @Test fun page(){
   val inst=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
   val home=inst.startActivitySync(android.content.Intent(inst.targetContext,Home::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as Home
   val web=(Home::class.java.getDeclaredField("library").apply{isAccessible=true}.get(home) as LibraryWindow).web
   fun js(s:String):String{
     val response=java.util.concurrent.CompletableFuture<String>()
     inst.runOnMainSync{web.evaluateJavascript(s){response.complete(it?:"")}}
     return response.get(4,java.util.concurrent.TimeUnit.SECONDS)
   }
   fun waitFor(s:String){
     for(n in 1..90){if(js(s)=="true")return;Thread.sleep(300)}
     error(s+" "+js("document.querySelector('dialog')?.innerText.slice(0,140)"))
   }
   try{
     waitFor("typeof data!=='undefined' && data.some(g=>g.name==='CLANNAD'&&g.eps[0].anilist===2167)")
     js("detail(data.findIndex(g=>g.name==='CLANNAD'),1);document.querySelector('.castAction').click()")
     waitFor("!!document.querySelector('.creditCard')")
     android.util.Log.i("ByCredits","cast "+js("document.querySelector('.creditCard').innerText"))
     js("document.querySelector('.creditCard').click()")
     waitFor("!!document.querySelector('.creditCard') && castTrail.length===2")
     android.util.Log.i("ByCredits","roles "+js("document.querySelector('.creditCard').innerText"))
     js("castBack();castBack()")
     waitFor("!!document.querySelector('.episodeGrid [data-index=\"1\"][aria-pressed=true]')")
   }finally{inst.runOnMainSync{home.finish()}}
 }
}