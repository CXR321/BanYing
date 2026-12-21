package dev.cxr.duo
import dev.cxr.arc.*
import org.junit.Test
import org.junit.Assert.*

class ScreenDragTest {
    @Test fun translateWithoutSnapping(){
        val s=ScreenShift(.13f,-.05f)
        s.drag(1,.4f,.2f)
        s.drag(2,.9f,.9f)
        assertEquals(.13f,s.x,.0001f)
        s.drag(1,.1f,.5f)
        assertEquals(-.07f,s.x,.0001f)
        assertEquals(.15f,s.y,.0001f)
        s.release()
        s.sticks(.1f,.1f,0f,0f)
        s.step(.02f)
        assertEquals(.15f,s.y,.0001f)
        s.sticks(0f,0f,1f,-1f)
        s.step(.02f)
        assertTrue(s.x>-.07f && s.y<.15f)
        s.drag(5,0f,0f)
        s.drag(5,30f,-10f)
        assertEquals(.85f,s.x,.0001f)
        assertEquals(-.65f,s.y,.0001f)
        s.release()
        s.reset()
        assertEquals(0f,s.x,0f)
        assertEquals(0f,s.y,0f)
    }
    @Test fun drag(){
        val drag=ScreenDrag()
        fun move(x:Float,y:Float)=drag.move(1,x,y,100,300)
        assertEquals("screenDrag",move(0f,0f))
        assertNull(move(.002f,.005f))
        assertNull(drag.move(2,2f,2f,100,300))
        assertEquals("zoom:15000",move(3f,0f))
        assertEquals("zoom:45",move(-1f,2f))
        assertFalse(drag.end(2))
        assertTrue(drag.end(1))
        move(0f,0f)
        assertEquals("depth:20000",move(0f,2f))
        assertEquals("depth:160",move(0f,-2f))
    }
    @Test fun edges(){
        for(z in 45..15000 step 61)for(d in 160..20000 step 43){
            val c=safeCurve(3,z,d)
            assertTrue(CinemaSurface(1,c,1.78f,z/100f,d/100f).rightEdge.z<-.99f)
        }
        assertEquals(3,safeCurve(3,10000,10000))
    }
}
