package dev.cxr.arc

import androidx.compose.runtime.*
import kotlin.math.abs
import kotlin.math.sign

// Offsets are ratios of screen depth. A drag on the 1.5 m edit plane
// therefore covers the same visual distance at all screen depths.
internal class ScreenShift(x0:Float=0f,y0:Float=0f){
    var moving by mutableStateOf(false)
    var x by mutableFloatStateOf(x0.coerceIn(-.85f,.85f))
        private set
    var y by mutableFloatStateOf(y0.coerceIn(-.65f,.65f))
        private set
    private fun set(a:Float,b:Float){
        if(!a.isFinite() || !b.isFinite())return
        x=a.coerceIn(-.85f,.85f)
        y=b.coerceIn(-.65f,.65f)
    }
    fun reset()=set(0f,0f)
    private var owner:Long?=null
    private var startX=0f
    private var startY=0f
    fun owns(id:Long)=owner==id
    fun drag(id:Long,px:Float,py:Float){
        if(!px.isFinite() || !py.isFinite())return
        if(owner==null){
            owner=id
            startX=x-px/1.5f
            startY=y-py/1.5f
        }else if(owns(id))set(startX+px/1.5f,startY+py/1.5f)
    }
    fun release(){owner=null}
    private fun speed(v:Float):Float{
        val t=((abs(v)-.18f)/.82f).coerceIn(0f,1f)
        return sign(v)*t*t*.55f
    }
    @Volatile private var vx=0f
    @Volatile private var vy=0f
    @Volatile private var sample=0L
    fun sticks(lx:Float,ly:Float,rx:Float,ry:Float){
        val left=lx*lx+ly*ly>rx*rx+ry*ry
        vx=speed(if(left)lx else rx)
        vy=speed(if(left)ly else ry)
        sample=System.nanoTime()
    }
    fun step(seconds:Float){
        if(owner==null && System.nanoTime()-sample<250_000_000L && (vx!=0f || vy!=0f)){
            val dt=seconds.coerceIn(0f,.05f)
            set(x+vx*dt,y+vy*dt)
        }
    }
}
