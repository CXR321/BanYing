package dev.cxr.duo

import kotlin.math.*
import org.junit.Test

class LaserTest {
    @Test fun hands(){
        val grip=LaserGrip()
        for(left in listOf(true,false)){
            val first=if(left)1 else 2
            grip.update(left,!left);check(grip.side==first)
            grip.update(true,true);check(grip.side==first)
            grip.update(!left,left);check(grip.side==3-first)
            grip.update(false,false);check(grip.side==0)
        }
    }
    @Test fun extendedProjection(){
        for(curve in 0..3)for(scale in listOf(.45f,1f,2f))for(depth in listOf(1.6f,3f,8f)){
            val s=CinemaSurface(1,curve,16f/9f,scale,depth)
            for(u in listOf(.01f,.5f,.99f))for(v in listOf(.01f,.5f,.99f)){
                val p=s.position(Mark(u,v))
                val hit=checkNotNull(s.hit(0f,0f,0f,p.x,p.y,p.z))
                check(abs(hit.u-u)+abs(hit.v-v)<.0001f)
            }
        }
    }
    @Test fun projection(){
        for(size in 0..2)for(curve in 0..3)for(aspect in listOf(1.33f,1.78f,2.39f)){
            val s=CinemaSurface(size,curve,aspect)
            for(x in listOf(-.32f,.32f))for(u in listOf(.01f,.5f,.99f))for(v in listOf(.01f,.5f,.99f)){
                val p=s.position(Mark(u,v))
                val m=checkNotNull(s.hit(x,-.28f,-.42f,p.x-x,p.y+.28f,p.z+.42f))
                val pinch=PinchPoint()
                pinch.begin(1,0);pinch.move(1,m)
                check(pinch.current(350)==m)
                check(abs(m.u-u)+abs(m.v-v)<.0001f)
                val peer=checkNotNull(PeerAim.parse("H 9 ${(m.u*10000).toInt()} ${(m.v*10000).toInt()}",9,0))
                check(abs(peer.mark.u-u)+abs(peer.mark.v-v)<.0003f)
                check(!peer.active(9,651) && !peer.active(10,0))
            }
            check(s.hit(0f,0f,0f,0f,1f,0f)==null)
        }
        check(PeerAim.parse("H 9",9,0)==null)
    }
}
