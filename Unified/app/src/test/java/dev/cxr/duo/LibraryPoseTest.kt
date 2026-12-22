package dev.cxr.duo
import dev.cxr.arc.libraryAngles
import org.junit.Test
import org.junit.Assert.*
import kotlin.math.*

class LibraryPoseTest {
    private val deg=PI.toFloat()/180f
    @Test fun seatedAndReclining(){
        for(head in listOf(-25f,0f,15f,30f,35f)){
            for(lift in listOf(-10f,0f,6.2f,12f)){
                val a=libraryAngles(head*deg,(head+lift)*deg)
                assertEquals(0f,head*deg+a.undo,.00001f)
                assertEquals((head+lift)*deg,a.elevation,.00001f)
            }
        }
    }
    @Test fun extremePositionsKeepLibraryToTheSide(){
        for(head in -90..90)for(lift in -80..100){
            val a=libraryAngles(head*deg,(head+lift)*deg)
            assertTrue(abs(a.elevation)<=48*deg)
            assertTrue(cos(a.elevation)*sin(67*deg)>.60f)
            if(abs(head)>=65)assertEquals(0f,a.undo,.0001f)
        }
    }
}
