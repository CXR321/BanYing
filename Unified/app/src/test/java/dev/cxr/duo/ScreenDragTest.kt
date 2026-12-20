package dev.cxr.duo
import dev.cxr.arc.*
import org.junit.Test
import org.junit.Assert.*

class ScreenDragTest {
    @Test fun drag(){
        val drag=ScreenDrag()
        fun move(x:Float,y:Float)=drag.move(1,x,y,100,300)
        assertEquals("screenDrag",move(0f,0f))
        assertNull(move(.002f,.005f))
        assertNull(drag.move(2,2f,2f,100,300))
        assertEquals("zoom:10000",move(2f,0f))
        assertEquals("zoom:45",move(-1f,2f))
        assertFalse(drag.end(2))
        assertTrue(drag.end(1))
        move(0f,0f)
        assertEquals("depth:10000",move(0f,2f))
        assertEquals("depth:160",move(0f,-2f))
    }
    @Test fun edges(){
        for(z in 45..10000 step 61)for(d in 160..10000 step 43){
            val c=safeCurve(3,z,d)
            assertTrue(CinemaSurface(1,c,1.78f,z/100f,d/100f).rightEdge.z<-.99f)
        }
        assertEquals(3,safeCurve(3,10000,10000))
    }
}
