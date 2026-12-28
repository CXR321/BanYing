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
    // Merge overlapping glyphs once per changed ASS frame in overlay coordinates.
    private val masks=ArrayList<android.graphics.Rect>()
    private var used=0
    private var bottomTop=1080
    private fun rebuildMasks(){
        used=0;bottomTop=1080
        frame?.images?.forEach { im->
            if(im.y+im.h/2>=810 && im.w>0 && im.h>0 && im.bitmap!=null && (im.color and 255)!=255)
                bottomTop=minOf(bottomTop,im.y)
            if(im.y>=260 || im.y+im.h<=0 || im.w<=0 || im.h<=0 || im.bitmap==null || (im.color and 255)==255)return@forEach
            val l=im.x-14;val t=im.y-8;val r=im.x+im.w+14;val b=im.y+im.h+8
            for(i in 0 until used){
                val a=masks[i]
                if(a.intersects(l,t,r,b) && kotlin.math.abs(a.centerY()-(t+b)/2)<22){
                    a.union(l,t,r,b);return@forEach
                }
            }
            if(used==masks.size)masks.add(android.graphics.Rect())
            masks[used++].set(l,t,r,b)
        }
    }
    fun maskTop(canvas:Canvas,ms:Int){
        prepare(ms)
        for(i in 0 until used)canvas.clipOutRect(masks[i])
    }
    fun prepare(ms:Int):Boolean{
        val key=event(ms)
        if(rendered==key)return occupiesTop()
        rendered=key
        val next=renderer.renderFrame(ms.toLong(),AssTexType.BITMAP_ALPHA)
        if(next==null || next.changed!=0 || frame==null){discard(frame,next);frame=next;rebuildMasks()}
        else discard(next,frame)
        return occupiesTop()
    }
    private fun occupiesTop()=used>0
    fun draw(canvas:Canvas,ms:Int,below:Boolean=false){
        prepare(ms)
        frame?.images?.forEach{image->
            val mask=image.bitmap?:return@forEach
            paint.color=((255-(image.color and 255)) shl 24) or (image.color ushr 8)
            val offset=if(below && image.y+image.h/2>=810)(1092f-bottomTop).coerceAtMost(270f) else 0f
            canvas.drawBitmap(mask,image.x.toFloat(),image.y+offset,paint)
        }
    }
    fun close(){discard(frame,null);frame=null;renderer.release();track.release();ass.release()}
}
