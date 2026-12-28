package dev.cxr.duo

import org.junit.Assert.*
import org.junit.Test

class DriftGuardTest {
    @Test fun bufferingAndOldSamplesCannotSeek(){
        val g=DriftGuard()
        for(t in 4000L..8000L step 100){
            assertFalse(g.correct(t,t,0,false,false,true,900))
            assertFalse(g.correct(t,t,0,true,false,true,900))
            assertFalse(g.correct(t,3000,0,true,true,true,900))
        }
        assertFalse(g.correct(9000,9000,0,true,true,true,1000))
        assertFalse(g.correct(9800,9000,0,true,true,true,1000))
        assertTrue(g.correct(9900,9800,0,true,true,true,1000))
    }
    @Test fun briefDriftAndCooldown(){
        val g=DriftGuard()
        assertFalse(g.correct(4000,4000,0,true,true,true,900))
        assertFalse(g.correct(4200,4200,0,true,true,true,200))
        assertFalse(g.correct(4900,4900,0,true,true,true,900))
        assertFalse(g.correct(5800,5800,4000,true,true,true,900))
        assertTrue(g.correct(7100,7100,4000,true,true,true,900))
    }
}
