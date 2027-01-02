package dev.cxr.arc

import android.media.MediaPlayer
import android.util.Log
import android.net.Uri
import org.json.JSONArray
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.pointer.pointerInput
import com.pico.spatial.ui.foundation.gesture.*
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.core.math.Quat
import kotlin.math.*
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalSpatialContainerRecenterManager
import com.pico.spatial.ui.platform.SpatialContainerRecenterListener
import dev.cxr.arc.platform.LaunchActivity
import kotlinx.coroutines.*

private fun projectionPitch(sign:Float):Quat {
    val half=sign*6.2f*PI.toFloat()/360f
    return Quat(sin(half),0f,0f,cos(half))
}
private fun roll(angle:Float)=Quat(0f,0f,sin(angle*.5f),cos(angle*.5f))
// Correct only the rotation around the optical axis. Straight overhead,
// gravity gives no stable horizontal reference, so use the headset's right axis.
private fun level(q:Quat):Quat {
    val right=q.rotateVector(Vector3(1f,0f,0f))
    val up=q.rotateVector(Vector3(0f,1f,0f))
    fun smooth(t:Float):Float {
        val x=t.coerceIn(0f,1f)
        return x*x*(3f-2f*x)
    }
    val vertical=smooth((hypot(right.y,up.y)-.12f)/.24f)
    val angle=atan2(right.y,up.y)
    // Past the zenith, gravity would roll the screen by 180°. Keep the
    // viewer's own horizontal reference there and when lying on one side.
    val upright=smooth((PI.toFloat()/2-abs(angle))/(PI.toFloat()/4))
    val correction=angle*vertical*upright
    return q*roll(-correction)
}
private data class Episode(val uri:Uri?,val id:String?,val title:String,var start:Int)
fun mainApp(scope: SpatialAppScope) = with(scope) {
    libraryContainer()
    Stage("ArcCinema") { PicoTheme { Cinema() } }
}

@Composable
fun Cinema() {
    val host = LaunchActivity.current ?: return
    val request = host.intent
    val mp = remember { CinemaPlayer() }
    var playbackSurface by remember { mutableStateOf<android.view.Surface?>(null) }
    var texture by remember { mutableStateOf<dev.cxr.arc.CinemaTarget?>(null) }
    var transform by remember { mutableStateOf<TransformComponent?>(null) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var resumeOnCancel by remember { mutableStateOf(false) }
    var spatial by remember { mutableStateOf<com.pico.spatial.core.container.SpatialViewContent?>(null) }
    val carrier=remember { Entity() }
    val hit=remember { Entity() }
    val prefs=remember { host.getSharedPreferences("cinema",0) }
    var environment by remember { mutableIntStateOf(prefs.getInt("environment",0)) }
    var hall by remember { mutableStateOf<Hall?>(null) }
    var aspect by remember { mutableFloatStateOf(16f/9f) }
    var sideOpen by remember { mutableStateOf(true) }
    var gripEntity by remember { mutableStateOf<Entity?>(null) }
    var sideEntity by remember { mutableStateOf<Entity?>(null) }
    val side=remember(host){dev.cxr.byp.banying.LibraryWindow(host,null,{v->host.onFile?.invoke(v)}){sideOpen=false}}
    dev.cxr.arc.ManageLibrary(side,sideOpen)
    DisposableEffect(side){
        host.sideLibrary=side
        onDispose{host.sideLibrary=null;host.runOnUiThread{side.dispose()}}
    }
    val sideWidth=LocalPhysicalLengthConverter.current.dpToLength(1000.dp,LengthUnit.Meters)
    LaunchedEffect(sideOpen,sideEntity){
        if(sideEntity!=null){if(sideOpen)side.resume() else side.pause()}
    }
    val panelWidth=LocalPhysicalLengthConverter.current.dpToLength(900.dp,LengthUnit.Meters)
    val oldZoom=listOf(82,100,125)[prefs.getInt("size",1).coerceIn(0,2)]
    var zoom by remember { mutableIntStateOf(prefs.getInt("zoom",oldZoom).coerceIn(45,15000)) }
    var distance by remember { mutableIntStateOf(prefs.getInt("distanceCm",300).coerceIn(160,20000)) }
    var tilt by remember { mutableIntStateOf(prefs.getInt("tiltDeg",0).coerceIn(-45,60)) }
    var screenDrag by remember { mutableStateOf(false) }
    LaunchedEffect(zoom,distance,tilt,screenDrag){
        if(!screenDrag)prefs.edit().putInt("zoom",zoom).putInt("distanceCm",distance).putInt("tiltDeg",tilt).apply()
    }
    var curve by remember { mutableIntStateOf(prefs.getInt("curve",1)) }
    val actualCurve=dev.cxr.arc.safeCurve(curve,zoom,distance)
    LaunchedEffect(curve){prefs.edit().putInt("curve",curve).apply()}
    var speed by remember { mutableFloatStateOf(1f) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(true) }
    var settings by remember { mutableStateOf(false) }
    val shift=remember { dev.cxr.arc.ScreenShift(prefs.getFloat("shiftX",0f),prefs.getFloat("shiftY",0f)) }
    DisposableEffect(shift.moving){
        onDispose {prefs.edit().putFloat("shiftX",shift.x).putFloat("shiftY",shift.y).apply()}
    }
    var dragging by remember { mutableStateOf(false) }
    var stamp by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("加载中") }
    var root by remember { mutableStateOf<Entity?>(null) }
    var remote by remember { mutableStateOf<Entity?>(null) }
    var film by remember { mutableStateOf<VideoComponent?>(null) }
    var applied by remember { mutableStateOf("") }
    fun parseQueue(request:android.content.Intent):List<Episode> =
        runCatching {
            val rows=JSONArray(request.getStringExtra("episodes")?:"[]")
            val clips=request.clipData!!
            require(rows.length() in 1..75 && rows.length()==clips.itemCount)
            List(rows.length()){ i ->
                val row=rows.getJSONArray(i)
                Episode(clips.getItemAt(i).uri,row.getString(0),row.getString(1),row.getInt(2))
            }
        }.getOrElse {listOf(Episode(request.data,request.getStringExtra("id"),"曲幕影院",request.getIntExtra("sec",0)))}
    var episodes by remember { mutableStateOf(parseQueue(request)) }
    var generation by remember { mutableIntStateOf(0) }
    var ended by remember { mutableStateOf(false) }
    var current by remember { mutableIntStateOf(request.getIntExtra("current",0).coerceIn(episodes.indices)) }
    var playlist by remember { mutableStateOf(false) }
    var autoplay by remember { mutableStateOf(prefs.getBoolean("auto",true)) }
    val title=episodes[current].title
    val empty=episodes[current].uri==null
    var browsing by remember { mutableStateOf(empty) }
    var local by remember { mutableStateOf<List<Episode>?>(null) }
    var progressId by remember(generation,current){mutableStateOf<String?>(episodes[current].id)}
    var lastSaved by remember(generation,current){mutableIntStateOf(-1)}
    var dmOn by remember { mutableStateOf(prefs.getBoolean("dm",true)) }
    var dmAuto by remember { mutableStateOf(prefs.getBoolean("dmAuto",true)) }
    var dmRefresh by remember(generation,current) { mutableIntStateOf(0) }
    var consumedRefresh by remember(generation,current){mutableIntStateOf(0)}
    var dmLabel by remember(generation,current){mutableStateOf("")}
    var dmKey by remember(generation,current){mutableStateOf<String?>(null)}
    var timeline by remember(generation,current){mutableStateOf<Timeline?>(null)}
    var folderNote by remember { mutableStateOf("") }
    val scopeDm=rememberCoroutineScope()
    var dmBuffer by remember {mutableStateOf<SurfaceRenderTexture?>(null)}
    var dmVideo by remember {mutableStateOf<VideoComponent?>(null)}
    var dmEntity by remember {mutableStateOf<Entity?>(null)}
    var dmTransform by remember {mutableStateOf<TransformComponent?>(null)}
    LaunchedEffect(generation,current){
        val uri=episodes[current].uri?:return@LaunchedEffect
        val name=withContext(Dispatchers.IO){videoName(host.contentResolver,uri)}
        dmKey=commentKey(name)
        if(dmKey==null && name.contains(" 弹幕"))dmLabel="弹幕已压入视频"
    }
    LaunchedEffect(generation,current,dmKey,dmRefresh,dmAuto,ready){
        if(!ready)return@LaunchedEffect
        val key=dmKey?:return@LaunchedEffect
        val manual=dmRefresh>0 && dmRefresh!=consumedRefresh
        val cr=host.contentResolver
        timeline=withContext(Dispatchers.IO){readComments(cr,key,duration)}
        if(manual||dmAuto){
            if(manual){consumedRefresh=dmRefresh;dmLabel="正在更新…"}
            val result=withContext(Dispatchers.IO){syncComments(cr,key,true)}
            if(result>0||timeline==null)timeline=withContext(Dispatchers.IO){readComments(cr,key,duration)}?:timeline
            dmLabel=when{
                result>0->(if(timeline?.simplified==true)"精简显示" else "已更新")+" · ${timeline?.count?:0} 条"
                result==-3->"弹弹play 拒绝请求 (403)"+if(timeline!=null)" · 使用缓存" else ""
                result==-4->"弹弹play 服务不可用"+if(timeline!=null)" · 使用缓存" else ""
                result==-2->if(timeline!=null)"使用缓存" else ""
                result==-1->if(timeline!=null)"离线 · 使用缓存" else "电脑未连接"
                result==0->if(timeline!=null)"保留上次弹幕" else "电脑暂无弹幕"
                else->""
            }
        }
    }
    LaunchedEffect(generation,current){side.captions.bind(episodes[current].uri)}
    val below=side.captions.below && side.captions.visible && side.captions.track!=null
    val subtitle=side.captions.track.takeIf{side.captions.visible}
    LaunchedEffect(dmBuffer,dmOn,timeline,subtitle,below,aspect,ready,generation,current){
        val layer=dmEntity?:return@LaunchedEffect
        layer.enabled=false
        val surface=dmBuffer?.acquireSurface()?:return@LaunchedEffect
        val track=if(dmOn)timeline else null
        if(!ready || (track==null && subtitle==null))return@LaunchedEffect
        var last=-1
        val clock=dev.cxr.arc.OverlayClock()
        try{
            while(isActive && surface.isValid){
                val begin=android.os.SystemClock.elapsedRealtime()
                val ms=clock.position(mp.currentPosition,playing,speed)
                if(last!=ms && (last<0 || track!=null || subtitle?.event(ms)!=subtitle?.event(last))){
                    withContext(Dispatchers.Default){
                        track.renderFrame(surface,ms,subtitle,aspect,below)
                    }
                    if(last<0)layer.enabled=true
                    last=ms
                }
                val frame=if(track!=null)COMMENT_FRAME_MS else 32L
                delay(if(playing)(frame-(android.os.SystemClock.elapsedRealtime()-begin)).coerceAtLeast(1L) else 90L)
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){if(!surface.isValid)return@LaunchedEffect;Log.e("ArcCinema","overlay",e);dmLabel="弹幕显示失败"}
        finally{layer.enabled=false}
    }
    var folderRetry by remember {mutableIntStateOf(0)}
    LaunchedEffect(browsing,folderRetry){
        if(!browsing)return@LaunchedEffect
        local=null
        var missing=false
        local=withContext(Dispatchers.IO){
            val folder=Uri.parse("content://dev.cxr.byp.banying.progress/videos")
            try{
                buildList<Episode>{
                    val cursor=host.contentResolver.query(folder,null,null,null,null)
                    if(cursor==null)missing=true
                    cursor?.use { files ->
                        while(files.moveToNext()){
                            val name=files.getString(1).replace(Regex("-[0-9a-fA-F]{8} ")," · ")
                            add(Episode(android.content.ContentUris.withAppendedId(folder,files.getLong(0)),null,name,0))
                        }
                    }
                }
            }catch(e:Exception){Log.w("ArcCinema","local folder unavailable",e);emptyList()}
        }
        Log.i("ArcCinema","local folder count=${local?.size}")
        if(missing && folderRetry==0)host.requestFolder()
    }
    val scope=rememberCoroutineScope()
    val tracker=remember { HMDTrackingProvider() }
    val world=remember { Entity() }
    var base by remember { mutableStateOf<Quat?>(null) }
    var trim by remember { mutableIntStateOf(0) }
    var centering by remember { mutableStateOf<Job?>(null) }
    var hallAnchor by remember { mutableStateOf<Entity?>(null) }
    var offset by remember { mutableFloatStateOf(1f) }
    var headPitch by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(sideOpen,side.mover.fallback,sideEntity,gripEntity,sideWidth,base,offset){
        val panel=sideEntity ?: return@LaunchedEffect
        val grip=gripEntity?:return@LaunchedEffect
        if(!sideOpen || !side.mover.fallback || base==null){
            side.mover.end()
            grip.enabled=false;panel.enabled=false
            return@LaunchedEffect
        }
        val input=checkNotNull(grip.components[TransformComponent::class.java])
        val tr=checkNotNull(panel.components[TransformComponent::class.java])
        fun place(){
            val facing=dev.cxr.arc.libraryRotation(headPitch,offset,tilt,shift.y,side.mover)
            tr.setPosition(dev.cxr.arc.libraryPosition(facing,side.mover.location.radius))
            tr.setQuaternion(facing)
            if(!side.mover.held){
                // Grip centre relative to the 1000 x 720 dp library attachment.
                input.setPosition(facing.rotateVector(Vector3(.0287f,-.476f,.012f-side.mover.location.radius)))
                input.setQuaternion(facing)
            }
        }
        tr.setScaleVector(Vector3(1.40f/sideWidth))
        input.setScaleVector(Vector3(1.40f/sideWidth))
        place()
        grip.enabled=true
        panel.enabled=true
        // AttachmentPanel can update its transform once during initial layout.
        launch{delay(350);place()}
        snapshotFlow{Triple(tilt,shift.y,side.mover.location to side.mover.held)}.collect{
            withFrameNanos{place()}
        }
    }
    fun rotateBy(degrees:Int){
        val q=base ?: return
        trim=degrees.coerceIn(-90,90)
        root?.components?.get(TransformComponent::class.java)?.setQuaternion(q*roll(trim*PI.toFloat()/180f)*projectionPitch(tilt/6.2f))
        hallAnchor?.components?.get(TransformComponent::class.java)?.setQuaternion(projectionPitch(-tilt/6.2f)*roll(-trim*PI.toFloat()/180f)*projectionPitch(-offset))
    }
    LaunchedEffect(tilt,root){rotateBy(trim)}
    fun center(source:String="manual") {
        val target=root ?: return
        centering?.cancel()
        centering=scope.launch {
            if(source=="system") delay(180)
            val pose=withTimeoutOrNull(1400){tracker.dataFlow.first().hmdPose}
                ?: tracker.latestData?.hmdPose
            if(pose==null){
                status="暂时无法定位，请再按居中"
                Log.w("ArcCinema","No pose: ${tracker.state}")
                return@launch
            }
            val tr=target.components[TransformComponent::class.java] ?: return@launch
            val q=level(pose.rotation)
            headPitch=asin(q.rotateVector(Vector3(0f,0f,-1f)).y.coerceIn(-1f,1f))
            // Explicit alignment uses the optical axis. Automatic centering retains the cinema preset.
            offset=if(source=="manual")0f else 1f
            if(source=="manual")tilt=0
            base=world.convertRotationFrom(q*projectionPitch(offset),null)
            tr.setPosition(world.convertPositionFrom(pose.position,null))
            rotateBy(0)
            target.enabled=true
            if(status.startsWith("暂时无法定位"))status=""
            val flat=q.rotateVector(Vector3(1f,0f,0f)).y
            val front=Vector3(0f,0f,-1f)
            val dot=Vector3.dot(q.rotateVector(front),pose.rotation.rotateVector(front))
            Log.i("ArcCinema","center $source forward=$dot rightY=$flat")
        }
    }
    DisposableEffect(tracker){
        Log.i("ArcCinema","tracking ${tracker.start()}")
        onDispose {centering?.cancel();tracker.stop()}
    }
    LaunchedEffect(root){ if(root!=null)center("start") }
    val recenter=LocalSpatialContainerRecenterManager.current
    DisposableEffect(recenter){
        val listener=object:SpatialContainerRecenterListener{
            override fun onRecenter(){
                Log.i("ArcCinema","system recenter")
                center("system")
                visible=true;stamp++
            }
        }
        recenter.register(listener)
        Log.i("ArcCinema","recenter subscribed")
        onDispose { recenter.unregister(listener);centering?.cancel() }
    }
    fun meshName()="64-"+actualCurve+".obj"
    LaunchedEffect(actualCurve,film){
        val v=film ?: return@LaunchedEffect
        val key=meshName()
        if(key==applied)return@LaunchedEffect
        try{
            // The SDK releases the previous mesh on replacement, including on A → B → A.
            val fresh=MeshResource.load(key)
            ensureActive()
            dmVideo?.setMesh(MeshResource.load(key))
            v.setMesh(fresh)
            applied=key
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            Log.e("ArcCinema","screen update failed",e)
            curve=prefs.getInt("curve",1)
            status="银幕切换失败，保留原设置"
            return@LaunchedEffect
        }
        Log.i("ArcCinema","curve=$curve")
    }
    LaunchedEffect(visible,remote){ remote?.enabled=visible }
    dev.cxr.arc.Projection(carrier,shift,transform,dmTransform,hit,remote,zoom,distance,aspect,actualCurve,panelWidth,empty,browsing,settings,screenDrag,below)
    LaunchedEffect(hall,distance,zoom){
        // Enlarge the 16 m backdrop with the screen, including its corners.
        hall?.room?.components?.get(TransformComponent::class.java)?.setScaleVector(Vector3(maxOf(1f,(distance+zoom*3f)/1350f)))
    }
    LaunchedEffect(hall,environment,current,playing,ready,generation,playbackSurface){
        val h=hall ?: return@LaunchedEffect
        h.room.enabled=environment!=2
        if(environment!=0)h.light(FloatArray(3),1f)
        else if(playing && ready) playbackSurface?.let { h.follow(it) }
    }
    LaunchedEffect(stamp,playing,settings,dragging,playlist,browsing){
        if(playing && !dragging && !settings && !browsing){
            delay(4000);visible=false;settings=false;playlist=false
        }
    }
    fun seek(ms:Int){
        if(!ready) return
        position=ms.coerceIn(0,duration)
        mp.seekTo(position.toLong(),MediaPlayer.SEEK_CLOSEST)
        stamp++
    }
    val anime=remember(mp){dev.cxr.arc.AnimeMode(host,mp::reroute){playbackSurface=it}}
    DisposableEffect(playbackSurface){
        host.videoOutput=playbackSurface
        onDispose{host.videoOutput=null}
    }
    LaunchedEffect(playing){anime.playback(playing)}
    val pan=remember(mp){dev.cxr.arc.PanMode(host)}
    pan.follow(host,episodes[current].uri,anime,ready,playing,speed){mp.currentPosition}
    fun act(cmd:String){
        stamp++
        visible=true
        when(cmd){
            "audioFailed" -> status="音轨暂不可用，请尝试其他音轨"
            "audioChanged" -> status=""
            "anime" -> anime.toggle()
            "pan" -> pan.cycle()
            "subToggle" -> side.captions.toggle()
            "subtitles" -> {sideOpen=true;settings=false;side.openCaptions()}
            "dm" -> {dmOn=!dmOn;Log.i("ArcCinema","comments enabled=$dmOn");prefs.edit().putBoolean("dm",dmOn).apply()}
            "dmSync" -> dmRefresh++
            "dmAuto" -> {dmAuto=!dmAuto;prefs.edit().putBoolean("dmAuto",dmAuto).apply()}
            "library" -> {sideOpen=!sideOpen;settings=false}
            "open" -> {
                resumeOnCancel=playing
                if(ready&&playing){mp.pause();playing=false}
                folderRetry=0
                browsing=true
            }
            "other" -> run{sideOpen=true;side.web.evaluateJavascript("browseMedia()",null)}
            "return" -> {
                if(empty)host.returnHome() else {
                    browsing=false
                    if(resumeOnCancel&&ready&&!ended&&!playing){mp.start();playing=true}
                    resumeOnCancel=false
                }
            }
            "cycleCurve" -> curve=(curve+1)%4
            "cycleSize" -> zoom=when{zoom<100->100;zoom<125->125;else->82}
            "play" -> if(browsing){if(empty)run{sideOpen=true;side.web.evaluateJavascript("browseMedia()",null)} else act("return")}else if(ready){
                if(playing) mp.pause() else {
                    if(ended){ended=false;status="";seek(0)}
                    mp.start()
                }
                playing=mp.isPlaying
            }else if(empty)run{sideOpen=true;side.web.evaluateJavascript("browseMedia()",null)}
            "exit" -> host.returnHome()
            "back" -> seek(position-10000)
            "forward" -> seek(position+10000)
            "move" -> if(!browsing){
                val enable=!(settings && shift.moving)
                settings=enable;shift.moving=enable;playlist=false
            }
            "positionReset" -> shift.reset()
            "settings" -> {shift.moving=false;settings=!settings;playlist=false}
            "list" -> {playlist=!playlist;settings=false}
            "auto" -> {autoplay=!autoplay;prefs.edit().putBoolean("auto",autoplay).apply()}
            "light" -> {environment=(environment+1)%3;prefs.edit().putInt("environment",environment).apply()}
            "center" -> {center();settings=false}
            "left" -> rotateBy(trim+1)
            "right" -> rotateBy(trim-1)
            "level" -> rotateBy(0)
            "drag" -> dragging=true
            "release" -> dragging=false
            "hide" -> {settings=false;playlist=false;visible=false}
            "speed" -> if(ready) {
                val next=when(speed){1f->1.25f;1.25f->1.5f;1.5f->2f;2f->.75f;else->1f}
                runCatching { mp.playbackParams=mp.playbackParams.setSpeed(next);if(!playing) mp.pause();speed=next }
            }
            "larger" -> zoom=(zoom+maxOf(5,zoom/25)).coerceAtMost(15000)
            "smaller" -> zoom=(zoom-maxOf(5,zoom/25)).coerceAtLeast(45)
            "near" -> distance=(distance-maxOf(10,distance/25)).coerceAtLeast(160)
            "far" -> distance=(distance+maxOf(10,distance/25)).coerceAtMost(20000)
            "screenReset" -> {shift.reset();zoom=100;distance=300;tilt=0;rotateBy(0)}
            "tiltUp" -> tilt=(tilt+1).coerceAtMost(60)
            "tiltDown" -> tilt=(tilt-1).coerceAtLeast(-45)
            "screenDrag" -> screenDrag=true
            "screenRelease" -> screenDrag=false
            else -> if(cmd.startsWith("zoom:")) zoom=cmd.substringAfter(':').toInt().coerceIn(45,15000)
                    else if(cmd.startsWith("depth:")) distance=cmd.substringAfter(':').toInt().coerceIn(160,20000)
                    else if(cmd.startsWith("tilt:")) tilt=cmd.substringAfter(':').toInt().coerceIn(-45,60)
                    else if(cmd.startsWith("curve")) curve=cmd.last().digitToInt()
        }
    }
    val action by rememberUpdatedState<(String)->Unit>(::act)
    var heldAdjustment by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings,browsing){if(!settings || browsing){screenDrag=false;heldAdjustment=null;shift.moving=false}}
    LaunchedEffect(heldAdjustment,settings,browsing,shift.moving){
        val cmd=heldAdjustment ?: return@LaunchedEffect
        if(!settings || browsing || shift.moving)return@LaunchedEffect
        delay(420)
        while(isActive && settings && heldAdjustment==cmd){
            action(cmd)
            delay(110)
        }
    }
    DisposableEffect(host){
        val provider=ControllerTrackingProvider()
        var prev=0
        val sticks=dev.cxr.arc.ScreenSticks()
        var queued:String?=null
        val listener=ControllerTrackingProvider.ControllerActionListener { state ->
            val l=state.left;val r=state.right
            val mask=(if(l.xButtonPressed||r.aButtonPressed) 1 else 0) or
                (if(l.yButtonPressed||r.bButtonPressed) 2 else 0) or
                (if(l.triggerPressed||r.triggerPressed) 4 else 0)
            val edge=(mask and prev.inv() and 5) or (prev and mask.inv() and 2)
            prev=mask
            val editing=settings && !browsing
            val moving=editing && shift.moving
            if(moving)shift.sticks(l.thumbstickValue.x,l.thumbstickValue.y,r.thumbstickValue.x,r.thumbstickValue.y)
            val cmd=sticks.update(editing,l.thumbstickPressed||r.thumbstickPressed,
                l.thumbstickValue.x,l.thumbstickValue.y,r.thumbstickValue.x,r.thumbstickValue.y)
            val repeat=if(editing && !moving)sticks.held else null
            // Compare consecutive input samples, even when the UI thread is busy.
            val changed=queued!=repeat
            queued=repeat
            if(edge!=0 || cmd!=null || changed)host.runOnUiThread {
                heldAdjustment=if(settings && editing && !browsing)repeat else null
                when{
                    edge and 1!=0 -> action("play")
                    edge and 2!=0 -> action("move")
                    edge and 4!=0 -> if(!visible) action("show") else stamp++
                    cmd=="settings" -> if(!browsing)action(cmd)
                    cmd!=null && !moving && !shift.moving && editing==(settings && !browsing) -> action(cmd)
                }
            }
        }
        provider.addControllerActionListener(listener)
        provider.start()
        onDispose {provider.removeControllerActionListener(listener);provider.stop()}
    }
    fun save(done:Boolean=false) {
        if(ended&&!done)return
        val id=progressId ?: return
        if(!ready) return
        val total=(mp.duration+999)/1000
        val sec=if(done) total else mp.currentPosition/1000
        episodes[current].start=if(done) 0 else sec
        if(sec<=0||(!done && sec==lastSaved))return
        lastSaved=sec
        saveProgress(host,id,sec,total)
    }
    LaunchedEffect(playing,ready,ended,position,current,generation){
        if(ready&&!playing&&!ended){delay(250);save()}
    }
    val saveBeforeSwitch by rememberUpdatedState<()->Unit> { save() }
    fun loadQueue(items:List<Episode>,startIndex:Int){
        saveBeforeSwitch()
        browsing=false;resumeOnCancel=false
        ready=false;playing=false;ended=false;position=0;duration=0
        mp.reset();anime.reset()
        episodes=items
        current=startIndex.coerceIn(items.indices)
        generation++;visible=true;settings=false;playlist=false;stamp++;status="加载中"
        Log.i("ArcCinema","queue replaced count=${items.size}")
    }
    DisposableEffect(mp) {
        host.command={action(it)}
        host.onFolder={ok-> if(ok)folderRetry++}
        host.onFile={next -> loadQueue(parseQueue(next),next.getIntExtra("current",0)) }
        host.onLeave = { heldAdjustment=null; if(ready) { saveBeforeSwitch(); if(playing)mp.pause(); playing=false;visible=true } }
        host.onVideos={uris ->
            if(uris.isNotEmpty()){
                loadQueue(uris.mapIndexed{index,uri->Episode(uri,null,"本地视频 ${index+1}",0)},0)
            }else{
                visible=true;stamp++
            }
        }
        onDispose {
            host.onLeave=null
            host.command=null
            host.onVideos=null
            host.onFolder=null
            host.onFile=null
            saveBeforeSwitch()
            mp.release();anime.reset(dispose=true);texture?.close()
        }
    }
    fun select(i:Int){
        playlist=false
        if(i !in episodes.indices || i==current)return
        save()
        ready=false;playing=false;ended=false;position=0;duration=0;status="加载中"
        mp.reset();anime.reset()
        current=i
        stamp++
    }
    LaunchedEffect(generation){
        val items=episodes
        if(items.first().uri==null||items.first().id!=null||items.first().uri?.authority=="dev.cxr.byp.banying.progress")return@LaunchedEffect
        val names=withContext(Dispatchers.IO){
            items.map { item ->
                val name=runCatching {
                    host.contentResolver.query(item.uri!!,arrayOf("_display_name"),null,null,null)?.use{
                        if(it.moveToFirst())it.getString(0) else null
                    }
                }.getOrNull()
                item.copy(title=name?:item.title)
            }
        }
        episodes=names
    }
    LaunchedEffect(texture,current,generation) {
        val target=texture ?: return@LaunchedEffect
        val uri=episodes[current].uri ?: run { status="选择头显里的视频"; return@LaunchedEffect }
        try {
            val item=episodes[current]
            if(item.id==null){
                val result=withContext(Dispatchers.IO){
                    val cr=host.contentResolver
                    val match=Regex("-([a-f0-9]{8}) (原片|弹幕|弹幕试看)[.][^.]+$").find(videoName(cr,uri))
                    val key=match?.let{it.groupValues[1]+if(it.groupValues[2]=="弹幕试看")":test" else ""}
                    val resume=key?.let{
                        runCatching {
                            cr.query(Uri.parse("content://dev.cxr.byp.banying.progress/history/$it"),null,null,null,null)?.use{c->
                                if(c.moveToFirst())c.getInt(0) else null
                            }
                        }.getOrNull()
                    }
                    if(key==null) localKey(uri) to localResume(host,uri) else key to resume
                }
                progressId=result.first
                if(item.start==0)item.start=result.second?:0
                Log.i("ArcCinema","local history matched=${progressId!=null} resume=${item.start}")
            }
            val source=probeVideo(host,uri)
            target.detach()
            val initial=target.select(source)
            val output=checkNotNull(initial.acquireSurface())
            playbackSurface=output
            mp.setSurface(target.input(host,source,output))
            mp.setDataSource(host,uri,source)
            mp.setOnPreparedListener {
                if(it.videoWidth>0 && it.videoHeight>0){
                    aspect=it.videoWidth.toFloat()/it.videoHeight
                }
                duration=it.duration;status="";ready=true
                side.nowPlaying(progressId)
                val tex=target.confirm(it.videoWidth,it.videoHeight,source.mode){next->
                    mp.reroute(next);playbackSurface=next
                }
                anime.prepared(film,tex,playbackSurface?:output,it.videoWidth,it.videoHeight,source.transfer==0&&it.canEnhance,it.viaVlc)
                val start=episodes[current].start*1000
                if(start in 1 until it.duration){
                    position=start
                    it.setOnSeekCompleteListener { player ->
                        Log.i("ArcCinema","seek target=$start actual=${player.currentPosition}")
                        player.setOnSeekCompleteListener(null)
                    }
                    it.seekTo(start.toLong(),MediaPlayer.SEEK_CLOSEST)
                }
                it.start()
                if(speed!=1f)runCatching { it.playbackParams=it.playbackParams.setSpeed(speed) }
                playing=true
                Log.i("ArcCinema","prepared ${it.videoWidth}x${it.videoHeight}")
            }
            mp.setOnInfoListener { _,what,_ -> Log.i("ArcCinema","info $what"); false }
            mp.setOnCompletionListener {
                save(true);ended=true;playing=false;visible=true;position=duration
                Log.i("ArcCinema","completed")
                if(autoplay && current<episodes.lastIndex)select(current+1)
                else status="播放完毕 · 可重播或打开其他视频"
            }
            mp.setOnErrorListener { _,w,e ->
                Log.e("ArcCinema","decode $w $e")
                ready=false;playing=false;visible=true;status="解码失败"; true
            }
            mp.prepareAsync()
        } catch(e:CancellationException){throw e}
        catch(e:Exception) { Log.e("ArcCinema","open",e); status="无法打开视频" }
    }
    LaunchedEffect(ready,ended,playing,current,generation) {
        var i=0
        while(ready && !ended && playing) {
            val sec=mp.currentPosition/1000
            position=mp.currentPosition
            if(++i%5==0) { save(); Log.i("ArcCinema","position=$sec") }
            delay(1000)
        }
    }
    val editScreen=settings && !browsing
    val screenInput=if(editScreen)Modifier.fillMaxSize().pointerInput(spatial,root,shift.moving){
        val scene=spatial?:return@pointerInput
        val anchor=root?:return@pointerInput
        val drag=dev.cxr.arc.ScreenDrag()
        try{
            detectSpatialPointerEvent(host,TargetEntity.any()){events->
                for(e in events){
                    val id=e.pointerId.value
                    if(!e.pressed){
                        if(shift.owns(id)){shift.release();action("screenRelease")}
                        if(drag.end(id))action("screenRelease")
                    }else if(e.targetedEntity===hit || drag.owns(id) || shift.owns(id)){
                        val v=scene.convertPosition(Vector3(e.x,e.y,e.z),ViewCoordinateSpace.Local,scene.localSpatialCoordinateSpace)
                        val p=anchor.convertPositionFrom(v,world)
                        if(shift.moving){
                            if(!shift.owns(id))action("screenDrag")
                            shift.drag(id,p.x,p.y)
                        }else drag.move(id,p.x,p.y,zoom,distance)?.let{action(it)}
                    }
                }
                false
            }
        }finally{shift.release();if(drag.active || screenDrag)action("screenRelease")}
    }else Modifier.fillMaxSize().pointerInput(Unit){
        detectSpatialTapGesture(host,TargetEntity.any()){
            if(it.targetEntity===hit) action("show")
        }
    }
    SpatialView(modifier=screenInput,attachments={
        AttachmentPanel("libraryCapture") { dev.cxr.arc.LibraryCapture(side.mover) }
        AttachmentPanel("library") {
            dev.cxr.arc.FloatingLibrary(side,side.mover)
        }
        AttachmentPanel("remote") {
            if(browsing) LocalFolder(local?.map { it.title },empty,dmAuto,folderNote,{action(it)},{i->
                val uri=local?.getOrNull(i)?.uri?:return@LocalFolder
                if(folderNote!="正在更新…")scopeDm.launch{
                    folderNote="正在更新…"
                    val n=withContext(Dispatchers.IO){
                        val cr=host.contentResolver
                        commentKey(videoName(cr,uri))?.let{syncComments(cr,it,true)}?:-1
                    }
                    folderNote=when{n>0->"已接收 $n 条";n==-3->"弹弹play 拒绝请求 (403)";n==-4->"弹弹play 服务不可用";n==-2->"使用缓存";n==0->"电脑暂无弹幕";else->"未连接电脑，保留本地弹幕"}
                }
            }){i->
                local?.getOrNull(i)?.let{ loadQueue(listOf(it),0) }
            } else Deck({if(ready)mp.sounds() else emptyList()},pan.label,texture?.hdrOutput.orEmpty(),anime.label,anime.viaVlc,shift.moving,title,side.captions.visible,dmKey!=null,dmOn,dmLabel,visible,playing,position,duration,status,
                zoom,distance,tilt,curve,speed,settings,playlist,autoplay,environment,current,trim,episodes.map{it.title},::select,{action(it)},{seek((it*duration).toInt())})
        }
    }, initial={ scene, panels ->
        spatial=scene
        val group=Entity()
        world.components[TransformComponent::class.java]=TransformComponent()
        scene.addEntity(world)
        group.components[TransformComponent::class.java]=TransformComponent()
        world.addChild(group)
        val levelRoom=Entity()
        levelRoom.components[TransformComponent::class.java]=TransformComponent().apply{setQuaternion(projectionPitch(-1f))}
        group.addChild(levelRoom)
        hallAnchor=levelRoom
        carrier.components[TransformComponent::class.java]=TransformComponent()
        group.addChild(carrier)
        root=group
        val screen=Entity()
        transform=TransformComponent().also {
            screen.components[TransformComponent::class.java]=it
            it.setPosition(Vector3(0f,0f,-3f))
        }
        val mat=VideoMaterial(BlendingMode.OPAQUE,VideoDimensionMode.MONO,MaterialCullingMode.BACK,Color4.BLACK)
        val first=meshName()
        val video=VideoComponent(MeshResource.load(first),mat)
        applied=first
        screen.components[VideoComponent::class.java]=video
        carrier.addChild(screen)
        film=video
        hit.components[TransformComponent::class.java]=TransformComponent().apply{setPosition(Vector3(0f,0f,-3.1f))}
        hit.components[InteractableComponent::class.java]=InteractableComponent()
        hit.components[CollisionComponent::class.java]=CollisionComponent(
            collisionShape=listOf(ShapeResource.createBox(Vector3(5.8f,3.6f,.01f))),
            physicsMaterial=PhysicsMaterialResource())
        group.addChild(hit)
        panels.entity("libraryCapture")?.let {
            it.enabled=false
            levelRoom.addChild(it)
            gripEntity=it
        }
        panels.entity("library")?.let {
            it.enabled=false
            levelRoom.addChild(it)
            sideEntity=it
        }
        panels.entity("remote")?.let {
            it.enabled=false
            group.addChild(it)
            remote=it
        }
        texture=dev.cxr.arc.CinemaTarget(video)
        try{
            val layer=Entity()
            layer.enabled=false
            dmTransform=TransformComponent().also{
                layer.components[TransformComponent::class.java]=it
                it.setPosition(Vector3(0f,0f,-2.994f))
            }
            val overlay=VideoComponent(MeshResource.load(first),VideoMaterial(BlendingMode.TRANSPARENT,VideoDimensionMode.MONO,MaterialCullingMode.BACK,Color4(0f,0f,0f,0f)))
            layer.components[VideoComponent::class.java]=overlay
            carrier.addChild(layer)
            val buffer=SurfaceRenderTexture(1920,1080,1)
            overlay.getVideoMaterial().bindSurfaceRenderTexture(buffer)
            dmVideo=overlay;dmEntity=layer;dmBuffer=buffer
        }catch(e:Exception){Log.e("ArcCinema","overlay init",e)}
        try{
            val room=Hall()
            room.create(levelRoom)
            hall=room
        }catch(e:Exception){Log.w("ArcCinema","Room unavailable",e)}
        Log.i("ArcCinema","stage ready")
    })
}
