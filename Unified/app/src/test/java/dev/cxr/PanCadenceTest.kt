package dev.cxr

import dev.cxr.arc.PanCadence
import org.junit.Assert.*
import org.junit.Test

class PanCadenceTest {
    @Test fun sourceClockAndSymmetricEdges(){
        for(fps in listOf(24.0,24000.0/1001))for(n in listOf(15,60,160,384)){
            val start=325908.9
            val end=start+1000*n/fps
            val grid=PanCadence(start,end,fps)
            for(hz in listOf(72,90,96,120)){
                val times=generateSequence(0){it+1}.map{start+it*1000.0/hz}.takeWhile{it<end}
                    .map{grid.sample(it)}.distinct().toList()
                assertEquals(2*n-5,times.size)
                assertEquals(start,times.first(),.001)
                val gaps=(times+end).zipWithNext{a,b->b-a}
                assertTrue(gaps.first()>38)
                assertTrue(gaps.take(7).zipWithNext().all{it.first>it.second})
                gaps.forEachIndexed{i,d->
                    assertEquals(d,gaps[gaps.lastIndex-i],.001)
                    if(i in 8 until gaps.size-8)assertEquals(500/fps,d,.001)
                }
            }
        }
    }
}
