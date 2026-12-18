package dev.cxr.duo

import dev.cxr.arc.ScreenSticks
import org.junit.Test

class SticksTest {
    @Test fun directions(){
        val s=ScreenSticks()
        fun push(ly:Float=0f,rx:Float=0f,ry:Float=0f)=s.update(true,false,0f,ly,rx,ry)
        check(push(1f)=="far" && push(-1f)=="near")
        check(push(ry=1f)=="larger" && push(ry=-1f)=="smaller")
        check(push(rx=1f)=="tiltUp" && push(rx=1f)==null && s.held=="tiltUp")
        check(push(rx=-1f)=="tiltDown")
        check(push(rx=.75f,ry=.75f)==null && s.held==null)
        check(push(rx=.1f)==null)
    }
    @Test fun noSeekOnExit(){
        val s=ScreenSticks()
        fun frame(edit:Boolean,x:Float,click:Boolean=false)=s.update(edit,click,0f,0f,x,0f)
        check(frame(false,0f,true)=="settings")
        check(frame(true,1f,true)==null)
        check(frame(true,0f)==null)
        check(frame(true,1f)=="tiltUp")
        check(frame(true,1f,true)=="settings")
        check(frame(false,1f)==null && s.held==null)
        check(frame(false,0f)==null)
        check(frame(false,1f)=="forward" && frame(false,-1f)=="back")
    }
}
