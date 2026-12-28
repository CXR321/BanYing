package dev.cxr.duo

// The two devices do not share a wall clock. Project recent host samples
// onto the guest monotonic clock before comparing them.
internal class GuestTimeline {
    private val anchors=LongArray(5)
    private val scratch=LongArray(5)
    private var count=0
    private var cursor=0
    private var last=0L
    private var epoch=0L
    private var anchor=0L
    fun clear(){count=0;cursor=0;last=0}
    fun accept(position:Int,arrival:Long,delay:Long,running:Boolean,revision:Long){
        if(!running || epoch!=revision || arrival-last>=900 || arrival<last)clear()
        epoch=revision;last=arrival
        if(!running){anchor=position.toLong();return}
        val value=position.toLong()-arrival+delay.coerceIn(0,500)
        anchors[cursor]=value
        cursor=(cursor+1)%anchors.size
        count=minOf(count+1,anchors.size)
        anchors.copyInto(scratch,0,0,count)
        scratch.sort(0,count)
        anchor=if(count==2)scratch[1] else scratch[count/2]
    }
    fun position(now:Long):Int{
        val value=if(count==0)anchor else anchor+now.coerceIn(last,last+3000)
        return value.coerceIn(0,Int.MAX_VALUE.toLong()).toInt()
    }
}
