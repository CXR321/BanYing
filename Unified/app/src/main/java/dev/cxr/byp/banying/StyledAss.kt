package dev.cxr.byp.banying

import android.graphics.Canvas
import android.graphics.Paint
import io.github.peerless2012.ass.Ass
import io.github.peerless2012.ass.AssTexType
import io.github.peerless2012.ass.AssFrame

/** Keep libass layers in script order. Reuse the last masks when only danmaku moved. */
internal class StyledAss(bytes:ByteArray){
    private val ass=Ass()
    private val track=ass.createTrack()
    private val renderer=ass.createRender()
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
    private var frame:AssFrame?=null
    private val boundaries:LongArray
    private val motion:BooleanArray
    init{
        try{
            track.readBuffer(bytes)
            val events=checkNotNull(track.getEvents())
            require(events.isNotEmpty())
            // Static dialogue needs one libass call per change, even with scrolling comments.
            val timed=Regex("""\\(?:k|kf|ko|kt|t|move|fad|fade)(?:[0-9(\s]|$)""",RegexOption.IGNORE_CASE)
            val changes=java.util.TreeMap<Long,Int>()
            for(e in events){
                val delta=if(!e.effect.isNullOrBlank()||timed.containsMatchIn(e.text.orEmpty()))1 else 0
                val end=e.start+e.duration
                changes[e.start]=(changes[e.start]?:0)+delta
                changes[end]=(changes[end]?:0)-delta
            }
            boundaries=changes.keys.toLongArray()
            var active=0
            motion=BooleanArray(boundaries.size){i->
                active+=changes.getValue(boundaries[i]);active>0
            }
            renderer.setStorageSize(1920,1080)
            renderer.setFrameSize(1920,1080)
            renderer.setCacheLimit(1024,32)
            renderer.setTrack(track)
        }catch(t:Throwable){close();throw t}
    }
    private var rendered=Int.MIN_VALUE
    fun event(ms:Int):Int{
        val hit=boundaries.binarySearch(ms.toLong())
        val index=if(hit<0)-hit-2 else hit
        return if(index>=0 && motion[index])ms/42 else -index-2
    }
    // The cinema draws into a software-locked Surface. It has finished reading
    // these masks before the next frame. Release native PICO buffers promptly.
    private fun discard(old:AssFrame?,keep:AssFrame?){
        if(old===keep)return
        old?.images?.forEach{img->
            val b=img.bitmap?:return@forEach
            if(!b.isRecycled && keep?.images?.none{it.bitmap===b}!=false)b.recycle()
        }
    }
    fun prepare(ms:Int):Boolean{
        val key=event(ms)
        if(rendered==key)return occupiesTop()
        rendered=key
        val next=renderer.renderFrame(ms.toLong(),AssTexType.BITMAP_ALPHA)
        if(next==null || next.changed!=0 || frame==null){discard(frame,next);frame=next}
        else discard(next,frame)
        return occupiesTop()
    }
    private fun occupiesTop()=frame?.images?.any{it.y<240 && it.y+it.h>0 && it.w>0}==true
    fun draw(canvas:Canvas,ms:Int){
        prepare(ms)
        frame?.images?.forEach{image->
            val mask=image.bitmap?:return@forEach
            paint.color=((255-(image.color and 255)) shl 24) or (image.color ushr 8)
            canvas.drawBitmap(mask,image.x.toFloat(),image.y.toFloat(),paint)
        }
    }
    fun close(){discard(frame,null);frame=null;renderer.release();track.release();ass.release()}
}
