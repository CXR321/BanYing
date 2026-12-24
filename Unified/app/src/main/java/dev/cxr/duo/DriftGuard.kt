package dev.cxr.duo

internal class DriftGuard {
    private var since=0L
    private var firstSample=0L
    fun reset(){since=0L}
    fun correct(now:Long,received:Long,seekAt:Long,available:Boolean,run:Boolean,wanted:Boolean,gap:Int):Boolean{
        if(!available || received==0L || now-received>=900 || (!run && wanted) || gap<=(if(run)750 else 180)){
            reset()
            return false
        }
        if(since==0L){since=now;firstSample=received}
        return received>firstSample && now-since>=700 && now-seekAt>3000
    }
}
