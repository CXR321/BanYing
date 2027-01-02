package dev.cxr.arc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import dev.cxr.byp.banying.LibraryWindow
import kotlin.math.*

internal val libraryRadius=hypot(1.68f,.71f)
internal val libraryYaw=atan2(1.68f,.71f)
internal data class LibraryLocation(val yaw:Float=libraryYaw,val pitch:Float?=null,val radius:Float=libraryRadius)

// Only the grab strip owns this state. Never write it to room or screen settings.
internal class LibraryMover {
    var fallback by mutableStateOf(false)
    var window by mutableStateOf(false)
    var location by mutableStateOf(LibraryLocation())
        private set
    var automaticPitch=0f
    private var origin:LibraryLocation?=null
    private var elevation=0f
    var held by mutableStateOf(false)
        private set
    internal var inputView:android.view.View?=null
    fun reset(){end();location=LibraryLocation()}
    fun depth(delta:Float){
        if(!held)location=location.copy(radius=(location.radius+delta).coerceIn(1.2f,2.7f))
    }
    fun begin(){
        origin=location
        elevation=location.pitch?:automaticPitch
        held=true
    }
    fun end(cancel:Boolean=false){
        if(cancel)origin?.let{location=it}
        origin=null
        held=false
    }
    // Total displacement from the stationary capture plane, never an
    // incremental displacement reported by the moving video library.
    fun drag(dx:Float,dy:Float){
        val p=origin?:return
        if(!dx.isFinite()||!dy.isFinite())return
        val yaw=p.yaw-atan2(dx,p.radius*cos(elevation))
        val pitch=elevation-atan2(dy,p.radius)
        location=p.copy(yaw=yaw.coerceIn(-1.74f,1.74f),pitch=pitch.coerceIn(-1f,1f))
    }
}

@Composable
internal fun FloatingLibrary(side:LibraryWindow,mover:LibraryMover){
    // PICO caps this attachment at 720 dp. Keep the full WebView height.
    Column(Modifier.size(1000.dp,720.dp),horizontalAlignment=Alignment.CenterHorizontally){
        if(mover.fallback)AndroidView(factory={
            side.web.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE,null)
            (side.web.parent as? android.view.ViewGroup)?.removeView(side.web)
            side.web
        },modifier=Modifier.size(1000.dp,680.dp))
        Box(Modifier.height(40.dp),contentAlignment=Alignment.Center){LibraryGrip(mover)}
    }
}
@Composable
private fun LibraryGrip(mover:LibraryMover){
    val held=mover.held
    val pill=RoundedCornerShape(32.dp)
    @Composable fun button(text:String,label:String,action:()->Unit){
        Box(Modifier.height(36.dp).width(if(text.length>1)76.dp else 54.dp)
            .clip(pill).background(Color(0xeb272530)).semantics{contentDescription=label}
            .clickable(onClick=action),contentAlignment=Alignment.Center){
            BasicText(text,style=TextStyle(color=Color.White,fontSize=if(text.length>1)17.sp else 24.sp))
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically){
        button("−","推远选片窗口"){mover.depth(.15f)}
        button("+","拉近选片窗口"){mover.depth(-.15f)}
        Box(Modifier.size(302.dp,36.dp).clip(pill)
            .background(if(held)Color(0xff613b50) else Color(0xed272530))
            ,contentAlignment=Alignment.Center){
            Box(Modifier.size(if(held)152.dp else 126.dp,6.dp).clip(pill)
                .background(if(held)Color(0xffffb0c9) else Color.White))
        }
        button("复位","恢复选片窗口默认位置"){mover.reset()}
    }
}

// Only the small grip intercepts input. Never move its coordinate system
// between pointer down and release. The visible bar lives on the panel.
@Composable
internal fun LibraryCapture(mover:LibraryMover){
    val view=androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view,mover){
        mover.inputView=view
        onDispose{mover.inputView=null;mover.end()}
    }
    Box(Modifier.size(302.dp,36.dp).background(Color(0x01000000))
        .semantics{contentDescription="按住拖动选片窗口"}
        .pointerInput(mover){
            val meters=1.4f/1000.dp.toPx()
            var x=0f;var y=0f
            try{
                detectDragGestures(
                    onDragStart={x=0f;y=0f;mover.begin()},
                    onDragEnd={mover.end()},
                    onDragCancel={mover.end(true)}
                ){change,delta->
                    change.consume()
                    x+=delta.x*meters;y+=delta.y*meters
                    mover.drag(x,y)
                }
            }finally{mover.end(true)}
        })
}
