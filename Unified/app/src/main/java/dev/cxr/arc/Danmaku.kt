package dev.cxr.arc

import android.content.ContentResolver
import android.graphics.*
import android.net.Uri
import android.util.Log
import org.json.JSONObject
import kotlin.math.*

private const val PROVIDER="content://dev.cxr.byp.banying.progress"
fun videoName(cr:ContentResolver,uri:Uri)=runCatching{
    cr.query(uri,arrayOf("_display_name"),null,null,null)?.use{ if(it.moveToFirst())it.getString(0) else null }
}.getOrNull().orEmpty()
fun commentKey(name:String)=Regex("-([a-f0-9]{8}) 原片[.][^.]+$").find(name)?.groupValues?.get(1)

fun syncComments(cr:ContentResolver,key:String,force:Boolean)=runCatching{
    cr.query(Uri.parse("$PROVIDER/sync/$key?force="+if(force)"1" else "0"),null,null,null,null)
        ?.use { if(it.moveToFirst())it.getInt(0) else -1 } ?: -1
}.getOrDefault(-1)

fun readComments(cr:ContentResolver,key:String,videoMs:Int=0)=runCatching {
    cr.openInputStream(Uri.parse("$PROVIDER/dm/$key"))?.bufferedReader()?.use{ Timeline(JSONObject(it.readText()),videoMs) }
}.onFailure { Log.w("ArcCinema","comments unavailable $it") }.getOrNull()

internal fun commentBudget(videoMs:Int)=if(videoMs>0) (videoMs/1440.0).roundToInt().coerceAtLeast(1) else Int.MAX_VALUE

class Timeline(data:JSONObject,videoMs:Int=0){
    val budget=commentBudget(videoMs)
    val simplified=data.getJSONArray("rows").length()>budget
    val sharedSubtitle=data.optJSONObject("externalSub")
    private data class Cue(val start:Int,val end:Int,val text:String,val color:Int,val y:Float,val width:Float,val fixed:Boolean)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply{
        textSize=data.getDouble("font").toFloat().coerceIn(18f,86f)
    }
    private val alpha=data.getInt("opacity").coerceIn(0,100)*255/100
    private val duration=data.getInt("duration").coerceIn(2000,30000)
    private val cues=ArrayList<Cue>()
    val count get()=cues.size
    init {
        val step=paint.textSize*1.2f
        val lanes=arrayOfNulls<Cue>(((1080*0.22f-12)/step).toInt().coerceIn(1,4))
        val recent=HashMap<String,Int>()

        val clean=Regex("""[\s\p{P}\p{Cf}]+""")
        val rows=data.getJSONArray("rows")

        for(i in 0 until rows.length()){
            val row=rows.getJSONArray(i)
            val time=row.getInt(0)
            val mode=row.getString(1)
            val fixed=mode=="Top"||mode=="Bottom"
            val text=row.getString(3).take(300)
            val key=if(simplified)java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFKC).lowercase().replace(clean,"").ifEmpty{text} else null
            if(key!=null && time-(recent[key]?:-30000)<8000)continue
            val w=paint.measureText(text)
            if(w>1650f)continue
            val lane=(if(mode=="Bottom")lanes.indices.reversed() else lanes.indices).firstOrNull{ n->
                val before=lanes[n]
                // Test spacing at entry and at the previous comment's exit.
                before==null || time>=before.end || (!fixed && !before.fixed &&
                    (time-before.start)*(1920f+before.width)/duration>before.width+32 &&
                    (before.end-time)*(1920f+w)/duration<1888f)
            } ?: continue
            val cue=Cue(time,time+(if(fixed)5000 else duration),text,row.getInt(2),10+lane*step-paint.ascent(),w,fixed)
            cues.add(cue);if(key!=null)recent[key]=time
            lanes[lane]=cue
        }
        // Sample across the whole film, after collision checks, including the ending.
        if(cues.size>budget){
            val n=cues.size
            for(k in 0 until budget)cues[k]=cues[((k+.5)*n/budget).toInt()]
            cues.subList(budget,n).clear()
        }
        Log.i("ArcCinema","comments loaded ${rows.length()} scheduled ${cues.size}")
    }
    fun draw(canvas:Canvas,ms:Int,width:Float=1920f){
        var lo=0
        var hi=cues.size
        while(lo<hi){
            val mid=(lo+hi)/2
            if(cues[mid].start<=ms)lo=mid+1 else hi=mid
        }
        for(i in lo-1 downTo 0){
            val c=cues[i]
            if(ms-c.start>max(duration,5000))break
            if(ms>=c.end)continue
            val x=if(c.fixed)(width-c.width)/2 else width-(width+c.width)*(ms-c.start)/duration
            paint.color=alpha shl 24
            canvas.drawText(c.text,x+1.5f,c.y+1.5f,paint)
            paint.color=(alpha shl 24) or (c.color and 0xffffff)
            canvas.drawText(c.text,x,c.y,paint)
        }
    }
}

// Both cinemas clear and submit a complete software canvas in one transaction.
// A hardware canvas can flicker on the PICO transparent video texture.
const val COMMENT_FRAME_MS=16L
// Smooth coarse VLC timestamps only for drawing. Never change the room clock.
class OverlayClock{
    private var sample=-1
    private var at=0L
    private var offset=0f
    fun position(raw:Int,playing:Boolean,rate:Float):Int{
        val now=android.os.SystemClock.elapsedRealtime()
        val age=now-at
        if(!playing || sample<0 || abs(raw-sample)>650 || raw<sample){
            sample=raw;at=now;offset=0f
            return raw
        }
        val estimate=sample+min(age,420L)*rate+offset*(1-age/300f).coerceAtLeast(0f)
        if(raw!=sample){
            offset=(estimate-raw).coerceIn(-90f,90f)
            sample=raw;at=now
            return (raw+offset).toInt()
        }
        return estimate.toInt()
    }
}
internal fun overlayWidth(aspect:Float)=(1080f*aspect).takeIf{it.isFinite() && it>0}?:1920f
fun Timeline?.renderFrame(surface:android.view.Surface,ms:Int,sub:dev.cxr.byp.banying.CaptionTrack?=null,aspect:Float=16f/9f,below:Boolean=false){
    val canvas=surface.lockCanvas(null)
    try{
        canvas.drawColor(0,PorterDuff.Mode.CLEAR)
        // Mild optical width correction for scope films, neutral at 16:9.
        val width=overlayWidth(aspect)/(1f+((aspect-16f/9f)*.18f).coerceIn(0f,.12f))
        canvas.scale(canvas.width/width,canvas.height/(if(below)1350f else 1080f))
        val margin=(width-1920f)/2
        canvas.translate(margin,0f)
        if(sub!=null){canvas.save();canvas.clipRect(-margin,0f,width-margin,860f)}
        if(this!=null){sub?.maskTop(canvas,ms);canvas.translate(-margin,0f);draw(canvas,ms,width)}
        if(sub!=null){canvas.restore();sub.draw(canvas,ms,below)}
    }finally{surface.unlockCanvasAndPost(canvas)}
}
