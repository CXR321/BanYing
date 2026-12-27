package dev.cxr.duo

import kotlin.math.abs

// Measure once per received timeline, not once per render/poll tick.
internal class AudioPace {
    private val offsets=IntArray(5)
    private val scratch=IntArray(5)
    private var cursor=0
    private var count=0
    private var sampled=-1L
    private var direction=0
    private var since=0L
    private var lastChange=0L
    private var applied=1f
    fun reset():Float{
        count=0;cursor=0;sampled=-1;direction=0;since=0;lastChange=0;applied=1f
        return applied
    }
    fun update(now:Long,received:Long,offset:Int):Float{
        if(received<=0 || now-received>=900 || abs(offset)>750)return reset()
        if(sampled==received)return applied
        if(sampled>=0 && received-sampled>=900)reset()
        sampled=received
        offsets[cursor]=offset
        cursor=(cursor+1)%offsets.size
        count=minOf(offsets.size,count+1)
        offsets.copyInto(scratch,0,0,count)
        scratch.sort(0,count)
        val typical=scratch[count/2]
        val sign=typical.compareTo(0)
        // A majority of three against two is typical of alternating clock jitter.
        val steady=if(sign>0)scratch[(count-1)/4]>65 else scratch[count-1-(count-1)/4]< -65
        val next=when{
            steady && abs(typical)>=160 -> sign
            abs(typical)>65 && (applied-1f)*sign>0 -> sign
            else -> 0
        }
        if(next!=direction){direction=next;since=now}
        val desired=if(next==0 || (applied-1f)*next<0)1f else 1f+next*.02f
        if(desired!=applied && now-since>=(if(desired==1f)240 else 900) && now-lastChange>=950){
            applied=desired;lastChange=now
        }
        return applied
    }
}

// Short decoder buffer notifications should not stop both players.
internal class BufferGate {
    private var since:Long?=null
    fun signal(active:Boolean,now:Long){
        if(!active)since=null else if(since==null)since=now
    }
    fun stalled(now:Long)=since?.let{now-it>=180}?:false
}
