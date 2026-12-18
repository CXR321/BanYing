package dev.cxr.arc

import kotlin.math.abs
import kotlin.math.max

/** One mapping for both cinemas. After a mode switch, wait for both sticks to centre. */
internal class ScreenSticks {
    private var previousMode:Boolean?=null
    private var pressed=false
    private var neutralRequired=false
    var held:String?=null
        private set

    fun update(editing:Boolean,click:Boolean,lx:Float,ly:Float,rx:Float,ry:Float):String? {
        val open=click && !pressed
        pressed=click
        if(click || previousMode?.let{it!=editing}==true){
            neutralRequired=true
            held=null
        }
        previousMode=editing
        if(click)return if(open)"settings" else null
        if(neutralRequired){
            if(max(max(abs(lx),abs(ly)),max(abs(rx),abs(ry)))<.35f)neutralRequired=false
            return null
        }
        val left=abs(lx)+abs(ly)>.6f
        val x=if(left)lx else rx
        val y=if(left)ly else ry
        val cmd=if(editing)when{
            abs(ly)>.72f -> if(ly>0)"far" else "near"
            abs(rx)>.72f && abs(rx)>abs(ry)+.08f -> if(rx>0)"tiltUp" else "tiltDown"
            abs(ry)>.72f && abs(ry)>abs(rx)+.08f -> if(ry>0)"larger" else "smaller"
            else -> null
        }else when{
            x>.78f -> "forward"
            x< -.78f -> "back"
            y>.72f -> "larger"
            y< -.72f -> "smaller"
            else -> null
        }
        if(cmd==held)return null
        held=cmd
        return cmd
    }
}
