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
            try{check(track.occupiesTop(1200));track.draw(android.graphics.Canvas(b),1200)}finally{track.close()}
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
            val answer=FutureTask<String>{a.host(host){b.join(guest)}}
            Thread(answer).start()
            check(answer.get(55,java.util.concurrent.TimeUnit.SECONDS).isNotEmpty())
            check(a.checkDigits.length==4 && a.checkDigits==b.checkDigits)
        }finally{host.close();guest.close()}
    }
}
