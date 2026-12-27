package dev.cxr.duo
import org.junit.Test
import org.junit.Assert.*

class GuestTimelineTest {
    @Test fun timingAndCongestion(){
        val t=GuestTimeline()
        for(i in 0..5){
            val at=10000L+i*240
            t.accept(3000+i*240,at+40,40,true,1)
            assertEquals(3110+i*240,t.position(at+110))
        }
        t.accept(4440,11650,40,true,1)
        assertEquals(4700,t.position(11700))
        t.accept(4680,11720,420,true,1)
        assertEquals(4800,t.position(11800))
    }
    @Test fun seekPauseAndStale(){
        val t=GuestTimeline()
        repeat(5){t.accept(10000+it*240,2000L+it*240,40,true,0)}
        t.accept(450,3200,40,true,1)
        assertEquals(510,t.position(3220))
        t.accept(521,3300,40,false,1)
        assertEquals(521,t.position(4950))
        t.accept(521,5000,60,true,1)
        assertEquals(601,t.position(5020))
        t.accept(901,6500,55,true,1)
        assertEquals(956,t.position(6500))
    }
    @Test fun intermittentSamplesNeverBuildCorrection(){
        val p=AudioPace()
        for(i in 1..10)assertEquals(1f,p.update(i*1000L,i*1000L,240),0f)
    }
}
