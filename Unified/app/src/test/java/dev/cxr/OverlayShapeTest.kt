package dev.cxr

import dev.cxr.arc.overlayWidth
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayShapeTest {
    @Test fun textPixelsStaySquare(){
        for(height in listOf(720,804,816,1080)){
            val width=overlayWidth(1920f/height)
            assertEquals(height/1080f,1920f/width,.00001f)
        }
    }
}
