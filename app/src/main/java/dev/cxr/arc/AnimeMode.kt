package dev.cxr.arc

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.widget.Toast
import androidx.compose.runtime.*
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture
import com.pico.spatial.core.ecs.VideoComponent

/** One local filter per cinema. Neither timeline nor network state changes on toggle. */
internal class AnimeMode(private val ctx:Context,private val route:(Surface)->Unit,
                        private val show:(Surface)->Unit){
    private val prefs=ctx.getSharedPreferences("cinema",0)
    private val main=Handler(Looper.getMainLooper())
    private var enabled by mutableStateOf(prefs.getBoolean("anime4k",false))
    private var active by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    var viaVlc by mutableStateOf(false)
        private set
    val label get()=when{
        !enabled -> "超分 关"
        loading -> "超分启动中"
        active -> "超分 4K"
        else -> "超分 待用"
    }
    private var gpu:AnimeRenderer?=null
    private var target:SurfaceRenderTexture?=null
    private var original:SurfaceRenderTexture?=null
    private var direct:Surface?=null
    private var film:VideoComponent?=null
    private var eligible=false
    private var routed=false
    private var playing=false
    private var smoothing=false
    private var sourceHeight=1080
    // Canvas coordinates are currently calibrated for full-height frames only.
    val supported get()=eligible && sourceHeight==1080
    val available get()=active
    fun smooth(on:Boolean){
        smoothing=on
        if(on && eligible && (!viaVlc||playing))start()
        if(!on && !enabled && gpu!=null)stop()
    }
    fun canvas(s:PanShot?,bitmap:android.graphics.Bitmap?){gpu?.canvas(s,bitmap) ?: bitmap?.recycle()}
    fun tick(ms:Int,speed:Float){gpu?.tick(ms,speed)}
    private val timeout=Runnable{if(loading && playing && routed)fail(IllegalStateException("No frame"))}
    private fun notify(s:String)=Toast.makeText(ctx,s,Toast.LENGTH_SHORT).show()
    fun prepared(video:VideoComponent?,tex:SurfaceRenderTexture,surface:Surface,w:Int,h:Int,canRoute:Boolean,viaVlc:Boolean){
        this.viaVlc=viaVlc
        film=video;original=tex;direct=surface
        sourceHeight=h
        eligible=w==1920 && h in 720..1080 && h%2==0 && canRoute && video!=null
        Log.i(AnimeRenderer.TAG,"prepared ${w}x$h viaVlc=$viaVlc eligible=$eligible")
        if(enabled && eligible && (!viaVlc || playing))start()
    }
    fun playback(value:Boolean){
        playing=value
        // Wait for room sync to finish its initial seek before reattaching VLC.
        if(value && viaVlc && (enabled||smoothing) && eligible && gpu==null)start()
        main.removeCallbacks(timeout)
        if(playing && loading && routed)main.postDelayed(timeout,3500)
        if(playing && !enabled && !smoothing && gpu!=null)stop()
    }
    fun toggle(){
        if(!enabled && !eligible){
            notify("请播放支持的 1920 宽 SDR 视频，当前保留原画")
            return
        }
        enabled=!enabled
        prefs.edit().putBoolean("anime4k",enabled).apply()
        if(enabled){
            if(gpu!=null)gpu?.compare(true) else if(!viaVlc || playing)start()
            if(!playing && !active)notify("继续播放后启用超分")
        }else if(smoothing || (active && !playing))gpu?.compare(false) else stop()
    }
    private fun bind(t:SurfaceRenderTexture,s:Surface){
        val mat=checkNotNull(film).getVideoMaterial()
        mat.unbindSurfaceRenderTexture()
        mat.bindSurfaceRenderTexture(t)
        show(s)
    }
    private fun start(){
        if(gpu!=null)return
        loading=true
        try{
            val t=SurfaceRenderTexture(3840,sourceHeight*2,3).apply{toGlobal()}
            target=t
            val out=checkNotNull(t.acquireSurface())
            lateinit var renderer:AnimeRenderer
            fun current(action:()->Unit){main.post{
                if(gpu===renderer)try{action()}catch(e:Exception){fail(e)}
            }}
            renderer=AnimeRenderer(ctx.assets,out,{input->current{
                routed=true
                route(input)
                playback(playing)
            }},{current{
                main.removeCallbacks(timeout)
                active=true
                bind(t,out)
                loading=false
                Log.i(AnimeRenderer.TAG,"4K bound 3840x${sourceHeight*2}")
            }},{e->current{fail(e)}},{main.post{runCatching{t.close()}}},sourceHeight)
            gpu=renderer
            renderer.start()
            renderer.compare(enabled)
        }catch(e:Exception){fail(e)}
    }
    private fun fail(e:Throwable){
        Log.w(AnimeRenderer.TAG,"Restoring original video",e)
        enabled=false
        prefs.edit().putBoolean("anime4k",false).apply()
        stop()
        notify(if(smoothing)"插帧不可用，已恢复原画" else "超分不可用，已恢复原画")
    }
    private fun stop(reset:Boolean=false,dispose:Boolean=false){
        main.removeCallbacks(timeout)
        if(routed && !reset)runCatching{route(checkNotNull(direct))}.onFailure{Log.w(AnimeRenderer.TAG,"restore decoder",it)}
        if(active && !dispose)runCatching{bind(checkNotNull(original),checkNotNull(direct))}.onFailure{Log.w(AnimeRenderer.TAG,"restore material",it)}
        val old=gpu
        gpu=null
        if(old!=null)old.close() else target?.close()
        target=null;loading=false;routed=false;active=false
    }
    fun reset(dispose:Boolean=false){
        smoothing=false
        stop(true,dispose)
        film=null;original=null;direct=null;eligible=false;viaVlc=false;playing=false
    }
}
