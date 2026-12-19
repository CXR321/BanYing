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
    init{
        try{
            track.readBuffer(bytes)
            require(!track.getEvents().isNullOrEmpty())
            renderer.setStorageSize(1920,1080)
            renderer.setFrameSize(1920,1080)
            renderer.setCacheLimit(1024,32)
            renderer.setTrack(track)
        }catch(t:Throwable){close();throw t}
    }
    private var rendered=-1
    fun prepare(ms:Int):Boolean{
        if(rendered==ms)return occupiesTop()
        rendered=ms
        val next=renderer.renderFrame(ms.toLong(),AssTexType.BITMAP_ALPHA)
        if(next==null || next.changed!=0)frame=next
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
    fun close(){frame=null;renderer.release();track.release();ass.release()}
}
