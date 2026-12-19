package dev.cxr
import android.graphics.*
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.byp.banying.CaptionTrack
import dev.cxr.arc.Timeline
import org.json.JSONObject
import org.junit.Test
import java.io.File
class OverlayTest {
 @Test fun video(){
    val inst=InstrumentationRegistry.getInstrumentation()
    val ctx=inst.targetContext
    org.junit.Assume.assumeTrue(inst.context.assets.list("")?.contains("sample.mkv")==true)
    val tmp=File(ctx.cacheDir,"probe.mkv")
    inst.context.assets.open("sample.mkv").use{src->tmp.outputStream().use{src.copyTo(it)}}
    val reader=android.media.ImageReader.newInstance(1920,1080,android.graphics.PixelFormat.RGBX_8888,4)
    val count=java.util.concurrent.atomic.AtomicInteger()
    reader.setOnImageAvailableListener({it.acquireLatestImage()?.use{count.incrementAndGet()}},android.os.Handler(android.os.Looper.getMainLooper()))
    val fd=android.os.ParcelFileDescriptor.open(tmp,android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    lateinit var video:dev.cxr.arc.SoftwareVideo
    inst.runOnMainSync{
        video=dev.cxr.arc.SoftwareVideo(ctx,fd)
        video.open(reader.surface,{},{},{})
    }
    try{
        Thread.sleep(3800)
        val before=count.get()
        inst.runOnMainSync{video.seek(1200)}
        Thread.sleep(3000)
        android.util.Log.i("OverlayTest","frames before="+before+" after="+count.get()+" ms="+video.position)
        check(before>5&&count.get()>before+5)
    }finally{
        inst.runOnMainSync{video.close()}
        reader.close()
        tmp.delete()
    }
 }
 @Test fun render(){
    val inst=InstrumentationRegistry.getInstrumentation()
    val a=inst.context.assets
    val sample=a.list("")?.contains("song.ass")==true
    val bytes=if(sample)a.open("song.ass").use{it.readBytes()} else """
[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,sans-serif,64,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,8,10,10,20,1
[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Dialogue: 0,0:18:55.00,0:18:59.00,Default,,0,0,0,,{\kf50}Test
""".trimIndent().toByteArray()
    val track=CaptionTrack("song.ass",android.util.Base64.encodeToString(bytes,2))
    val rows=org.json.JSONArray()
    for(i in 0..5000)rows.put(org.json.JSONArray().put(i*280).put("Normal").put(0xffffff).put("Line "+i))
    val dm=Timeline(if(sample)JSONObject(a.open("dm.json").bufferedReader().use{it.readText()})
       else JSONObject().put("font",38).put("duration",11000).put("opacity",50).put("rows",rows))
    val bmp=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bmp)
    android.util.Log.i("OverlayTest","filtered="+dm.count)
    check(dm.count in 1..1450)
    for(t in listOf(1138200,1142000,650000,1138200)){
        canvas.drawColor(Color.DKGRAY)
        val reserved=track.occupiesTop(t)
        if(t==1138200)check(reserved)
        if(!reserved)dm.draw(canvas,t)
        track.draw(canvas,t)
        if(sample)File(inst.targetContext.getExternalFilesDir(null),"test$t.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    track.close()
 }
}