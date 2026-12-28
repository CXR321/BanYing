package dev.cxr.arc

import kotlin.math.roundToInt

/**
 * One time grid per shot, independent of headset refresh. Integrate a smoothstep
 * in source-frame units so cadence changes, but the camera follows movie time.
 * Five source frames at each end cost exactly five output frames in total.
 */
internal class PanCadence(start:Double,end:Double,fps:Double){
    private val step=1000.0/fps
    private val frames=((end-start)/step).roundToInt()
    private val ramp=minOf(5,frames/2).coerceAtLeast(1)
    private val slots=2*frames-ramp
    private fun edge(k:Int):Double{
        if(k==0)return 0.0
        if(k>=1.5*ramp)return (k+ramp*.5)*.5
        var lo=0.0
        var hi=1.0
        repeat(24){
            val x=(lo+hi)*.5
            if(ramp*(x+x*x*x*(1-.5*x))<k)lo=x else hi=x
        }
        return ramp*(lo+hi)*.5
    }
    // The final endpoint belongs to the original decoder.
    private val times=DoubleArray(slots){k->
        if(2*k<=slots)start+step*edge(k) else end-step*edge(slots-k)
    }
    fun sample(time:Double):Double{
        val hit=times.binarySearch(time)
        return times[if(hit>=0)hit else (-hit-2).coerceAtLeast(0)]
    }
}
