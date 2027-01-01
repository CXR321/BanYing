package dev.cxr
import android.net.Uri
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.byp.banying.*
import dev.cxr.duo.*
import org.json.*
import org.junit.Test
import java.io.File
import java.util.concurrent.FutureTask

class RoomFeatureTest{
    private val inst=InstrumentationRegistry.getInstrumentation()
    @Test fun pausedQueue(){
        val h=Room(inst.targetContext,true).listen()
        val g=Room(inst.targetContext)
        try{
            g.join(h.invite)
            Thread.sleep(500)
            g.suspendStage()
            repeat(200){i->
                h.send("1:T 0 $i 0 0 1")
                g.send("1:R 0")
                Thread.sleep(10)
            }
            Thread.sleep(600)
            g.resumeStage()
            check(h.connected && g.connected)
            check(g.nextControl()=="1:T 0 199 0 0 1" && g.nextControl()==null)
            check(h.nextControl()=="1:R 0")
        }finally{g.close();h.close()}
    }
    @Test fun sparse(){
        val rows=JSONArray()
        repeat(3){rows.put(JSONArray().put(it*500).put("Normal").put(0xffffff).put("test"))}
        check(dev.cxr.arc.Timeline(JSONObject().put("rows",rows).put("font",40).put("opacity",90).put("duration",6000)).count==3)
    }
    @Test fun budget(){
        fun count(n:Int,minutes:Int):Int{
            val rows=JSONArray()
            repeat(n){rows.put(JSONArray().put(it*minutes*60000L/n).put("Normal").put(0xffffff).put("弹幕$it"))}
            return dev.cxr.arc.Timeline(JSONObject().put("rows",rows).put("font",40).put("opacity",90).put("duration",6000),minutes*60000).count
        }
        check(count(999,24)==999 && count(1000,24)==1000 && count(5000,24)==1000)
        check(count(4800,96)==4000 && count(3100,96)==3100)
    }
    @Test fun changeWhilePlaying(){
        val ctx=inst.targetContext
        val h=Room(ctx,true).listen()
        val g=Room(ctx)
        val tmp=File.createTempFile("room",".mp4",ctx.cacheDir)
        fun waitUntil(test:()->Boolean){
            repeat(100){if(test())return;Thread.sleep(60)}
            error("timeout")
        }
        try{
            tmp.writeBytes(ByteArray(4096){42})
            g.join(h.invite)
            waitUntil{g.guestEnabled && h.connected}
            for((from,to) in listOf(h to g,g to h)){
                val id=(from.film?.id?:0)+1
                from.publish(Uri.fromFile(tmp),resumeSec=0)
                waitUntil{from.film?.id==id && to.film?.id==id}
                val film=checkNotNull(to.film)
                repeat(2){i->
                    val sub=JSONObject().put("name","track$i.srt").put("content","a".repeat(170000))
                    val payload=JSONObject().put("externalSub",sub).toString().toByteArray()
                    from.shareTrack(checkNotNull(from.film),payload)
                    waitUntil{film.subtitles.value?.revision==i+1}
                    val got=to.fetchTrack(film,checkNotNull(film.subtitles.value))
                    check(got.toString()==sub.toString() && to.film===film)
                    val page=ByteArray(128)
                    to.fetch(film,0,page,page.size)
                    check(page.all{it==42.toByte()})
                }
            }
        }finally{h.close();g.close();tmp.delete()}
    }
    @Test fun sharedAss(){
        val script="""[Script Info]
PlayResX: 1920
PlayResY: 1080
; editor path private
[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,sans-serif,64,&H00FF00FF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,8,10,10,20,1
[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Dialogue: 0,0:00:01.00,0:00:06.00,Default,,0,0,0,,{\kf50}Test"""
        val sub=JSONObject().put("name","private/song.ass").put("content",Base64.encodeToString(script.toByteArray(),2))
        val data=JSONObject(String(packSharedTrack(JSONObject().put("rows",JSONArray()),sub)!!)).getJSONObject("externalSub")
        val decoded=String(Base64.decode(data.getString("content"),2))
        check(!decoded.contains("private") && data.getString("name")=="song.ass" && "Style: Default" in decoded)
        fun render(o:JSONObject):android.graphics.Bitmap{
            val track=CaptionTrack("song.ass",o.getString("content"))
            val b=android.graphics.Bitmap.createBitmap(1920,1080,android.graphics.Bitmap.Config.ARGB_8888)
            try{
                check(track.occupiesTop(1200))
                val canvas=android.graphics.Canvas(b)
                canvas.save()
                track.maskTop(canvas,1200)
                canvas.drawColor(android.graphics.Color.GREEN)
                canvas.restore()
                check(b.getPixel(50,45)!=0)
                check((0..160).any{b.getPixel(960,it)==0})
                b.eraseColor(0)
                track.draw(canvas,1200)
            }finally{track.close()}
            return b
        }
        check(render(sub).sameAs(render(data)))
    }
    @Test fun localSrt(){
        org.junit.Assume.assumeTrue(inst.context.assets.list("")!!.contains("dual.mkv"))
        val f=File(inst.targetContext.cacheDir,"dual.mkv")
        try{
            inst.context.assets.open("dual.mkv").use{src->f.outputStream().use{src.copyTo(it)}}
            val o=JSONObject().put("files",JSONArray())
            LocalMkv.add(inst.targetContext,Uri.fromFile(f),"auto",o)
            check(o.getJSONArray("files").length()==2)
            val text=String(Base64.decode(o.getString("content"),2))
            check(" --> " in text && text.length>5000)
            CaptionTrack(o.getString("name"),o.getString("content")).close()
        }finally{f.delete()}
    }
    @Test fun onlyMovieTrack(){
        val id=InstrumentationRegistry.getArguments().getString("movieId")
        org.junit.Assume.assumeNotNull(id)
        val uri=Uri.parse("content://dev.cxr.byp.banying.progress/stream/$id/1")
        val packet=checkNotNull(attachSubtitle(inst.targetContext,uri,null))
        val sub=JSONObject(String(packet)).getJSONObject("externalSub")
        check(!sub.has("files") && sub.getString("name").endsWith(".ass",true))
        CaptionTrack(sub.getString("name"),sub.getString("content")).close()
    }
    @Test fun fromComputer(){
        val id=InstrumentationRegistry.getArguments().getString("videoId")
        org.junit.Assume.assumeNotNull(id)
        val uri=Uri.parse("content://dev.cxr.byp.banying.progress/stream/$id/1")
        val packet=checkNotNull(attachSubtitle(inst.targetContext,uri,null))
        val sub=dev.cxr.arc.Timeline(JSONObject(String(packet))).sharedSubtitle!!
        check(!sub.has("files") && sub.getString("name").contains("简体"))
        CaptionTrack(sub.getString("name"),sub.getString("content")).close()
    }
    @Test fun shortCode(){
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("network")=="yes")
        val code=ShortRoom.generate()
        check(code.length==4)
        val a=ShortRoom(code);val b=ShortRoom(code)
        val host=Room(inst.targetContext,true);val guest=Room(inst.targetContext,false)
        try{
            val answer=FutureTask<String>{a.host(host){
                val contender=Room(inst.targetContext,true)
                try{
                    try{b.host(contender,true){error("duplicate owner")};error("duplicate owner")}
                    catch(_:ShortRoom.Occupied){b.join(guest)}
                }finally{contender.close()}
            }}
            Thread(answer).start()
            check(answer.get(55,java.util.concurrent.TimeUnit.SECONDS).isNotEmpty())
            check(a.checkDigits.length==4 && a.checkDigits==b.checkDigits)
        }finally{host.close();guest.close()}
    }
}
