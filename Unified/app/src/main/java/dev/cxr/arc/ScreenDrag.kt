package dev.cxr.arc

import kotlin.math.*

// The edit collision plane stays at 1.5 m as the film moves. Lock the
// dominant direction once so a pinch cannot change two values at once.
internal class ScreenDrag{
    private var owner:Long?=null
    val active get()=owner!=null
    private var x=0f
    private var y=0f
    private var size=0
    private var depth=0
    private var horizontal:Boolean?=null
    fun owns(id:Long)=owner==id
    fun end(id:Long):Boolean{
        if(!owns(id))return false
        owner=null
        return true
    }
    fun move(id:Long,px:Float,py:Float,zoom:Int,distance:Int):String?{
        if(!px.isFinite()||!py.isFinite())return null
        if(!active){
            owner=id;x=px;y=py;size=zoom;depth=distance;horizontal=null
            return "screenDrag"
        }
        if(!owns(id))return null
        val dx=px-x
        val dy=py-y
        if(horizontal==null){
            if(max(abs(dx),abs(dy))<.018f)return null
            horizontal=abs(dx)>abs(dy)
        }
        return if(horizontal==true)"zoom:"+(size*exp(2.5f*dx)).roundToInt().coerceIn(45,10000)
            else "depth:"+(depth*exp(2.5f*dy)).roundToInt().coerceIn(160,10000)
    }
}
