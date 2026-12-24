package dev.cxr.arc

import androidx.compose.runtime.*
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

@Composable
internal fun Projection(carrier:Entity,shift:ScreenShift,transform:TransformComponent?,dmTransform:TransformComponent?,hit:Entity,
    remote:Entity?,zoom:Int,distance:Int,aspect:Float,curve:Int,panelWidth:Float,
    empty:Boolean,browsing:Boolean,settings:Boolean,screenDrag:Boolean,below:Boolean){
    // Match screens.cjs: a 64° mesh at 3 m. Scale all three axes about
    // its centre so zoom changes the physical size without moving the centre.
    val scale=zoom/100f
    val depth=distance/100f
    val half=Math.toRadians(32.0)
    val arc=half*listOf(0.0,.4,.72,1.0)[curve]
    val radius=if(arc==0.0)0.0 else 3*tan(half)/(sin(arc)+tan(half)*(1-cos(arc)))
    val sag=(radius*(1-cos(arc))).toFloat()*scale
    val halfWidth=(if(arc==0.0)3*tan(half) else radius*arc).toFloat()*scale
    val edgeDepth=(depth-sag).coerceAtLeast(.5f)
    val slope=halfWidth/(aspect*edgeDepth)
    LaunchedEffect(shift.moving){
        if(shift.moving){
            var last=withFrameNanos{it}
            while(true){
                val now=withFrameNanos{it}
                shift.step((now-last)*1e-9f)
                last=now
            }
        }
    }
    // Position changes never resize the video, redraw captions or rebuild the mesh.
    LaunchedEffect(carrier,transform,depth,settings){
        val tr=carrier.components[TransformComponent::class.java] ?: return@LaunchedEffect
        val input=hit.components[TransformComponent::class.java] ?: return@LaunchedEffect
        val z=if(settings)1.5f else depth+.1f
        snapshotFlow { shift.x to shift.y }.collect { (x,y) ->
            tr.setPosition(Vector3(depth*x,depth*y,0f))
            input.setPosition(Vector3(x*z,y*z,-z))
        }
    }
    LaunchedEffect(transform,dmTransform,scale,depth,aspect,curve,settings,below){
        val xyz=Vector3(scale,scale*16f/(9f*aspect),scale)
        transform?.apply{setPosition(Vector3(0f,0f,-depth));setScaleVector(xyz)}
        val extra=if(below)0.25f else 0f
        dmTransform?.apply{
            setPosition(Vector3(0f,-extra*halfWidth/aspect,-depth+maxOf(.006f,depth*.001f)))
            setScaleVector(Vector3(scale,scale*16f/(9f*aspect)*(1+extra),scale))
        }
        hit.components[TransformComponent::class.java]?.apply{
            val z=if(settings)1.5f else depth+.1f
            val x=if(arc==0.0)halfWidth else (radius*sin(arc)).toFloat()*scale
            setScaleVector(Vector3(2.06f*x*z/(edgeDepth*5.8f),2.06f*slope*z/3.6f,1f))
        }
    }
    LaunchedEffect(remote,slope,edgeDepth,panelWidth,empty,browsing,settings,screenDrag){
        val tr=remote?.components?.get(TransformComponent::class.java) ?: return@LaunchedEffect
        if(screenDrag && settings && !browsing)return@LaunchedEffect
        // Keep the controls closer than even the nearest curved edge while editing.
        val z=minOf(if(settings && !browsing)1.22f else 2.35f,edgeDepth-.06f)
        val width=z*(1.85f/2.35f)
        val drop=z*minOf(slope+.034f,.56f)+width*346f/1800f
        tr.setScaleVector(Vector3(width/panelWidth))
        tr.setPosition(Vector3(0f,if(empty||browsing)0f else -drop,-z))
    }
}

internal fun safeCurve(requested:Int,zoom:Int,distance:Int):Int{
    // Keep both edges ahead of the viewer even at maximum magnification.
    val half=Math.toRadians(32.0)
    for(i in requested.coerceIn(0,3) downTo 1){
        val angle=half*listOf(0.0,.4,.72,1.0)[i]
        val sag=3*tan(half)*(1-cos(angle))/(sin(angle)+tan(half)*(1-cos(angle)))
        if(distance-zoom*sag>=100)return i
    }
    return 0
}
