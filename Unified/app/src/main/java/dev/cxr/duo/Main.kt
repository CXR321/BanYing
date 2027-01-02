package dev.cxr.duo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import dev.cxr.arc.renderFrame
import dev.cxr.arc.COMMENT_FRAME_MS

import dev.cxr.arc.Hall
import dev.cxr.arc.Timeline
import android.util.Log
import android.content.ContentValues
import android.net.Uri
import org.json.JSONArray
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.pointer.pointerInput
import com.pico.spatial.ui.foundation.gesture.*
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.pico.spatial.core.container.SpatialViewContent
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
import dev.cxr.duo.platform.LaunchActivity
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
fun mainApp(scope: SpatialAppScope) = with(scope) {
    // PICO can restore a suspended stage as a normal system window.
    DefaultWindowContainer {
        val launch=LaunchActivity.current
        BasicText(if(launch==null)"请返回番映重新进入影院" else "点此重新进入双人影院",
            modifier=Modifier.clickable{launch?.leaveForPicker("restore")}.padding(32.dp),
            style=TextStyle(color=Color.White,fontSize=24.sp))
    }
    Stage("DuoCinema") { PicoTheme { Cinema() } }
}

@Composable
fun Cinema() {
    val host = LaunchActivity.current ?: return
    val room = remember(host){Room.active} ?: return
    val screen=remember { Entity() }
    val mp = remember { RoomPlayer(host) }
    var texture by remember { mutableStateOf<dev.cxr.arc.CinemaTarget?>(null) }
    var transform by remember { mutableStateOf<TransformComponent?>(null) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var spatial by remember { mutableStateOf<SpatialViewContent?>(null) }
    val carrier=remember { Entity() }
    val hit=remember { Entity() }
    val prefs=remember { host.getSharedPreferences("cinema",0) }
    var environment by remember { mutableIntStateOf(prefs.getInt("environment",0)) }
    var hall by remember { mutableStateOf<Hall?>(null) }
    var aspect by remember { mutableFloatStateOf(16f/9f) }
    var sideOpen by remember { mutableStateOf(true) }
    var gripEntity by remember { mutableStateOf<Entity?>(null) }
    var sideEntity by remember { mutableStateOf<Entity?>(null) }
    val side=remember(host){dev.cxr.byp.banying.LibraryWindow(host,room,null){sideOpen=false}}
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
    var mic by remember { mutableStateOf(false) }
    val companion=remember{Companion(room)}
    val controller=remember{ControllerTrackingProvider()}
    var foreground by remember{mutableStateOf(true)}
    var headSeconds by remember{mutableIntStateOf(0)}
    var showFriend by remember{mutableStateOf(prefs.getBoolean("friend",true))}
    val sync=remember{Sync(room,mp)}
    var connection by remember{mutableStateOf("连接中")}
    var stream by remember{mutableStateOf<RemoteMovie?>(null)}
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
    var status by remember { mutableStateOf("已连接 · 看向左侧番映选片投屏") }
    var root by remember { mutableStateOf<Entity?>(null) }
    var remote by remember { mutableStateOf<Entity?>(null) }
    var film by remember { mutableStateOf<VideoComponent?>(null) }
    var applied by remember { mutableStateOf("") }
    var dmBuffer by remember {mutableStateOf<SurfaceRenderTexture?>(null)}
    var dmVideo by remember {mutableStateOf<VideoComponent?>(null)}
    var dmEntity by remember {mutableStateOf<Entity?>(null)}
    var dmTransform by remember {mutableStateOf<TransformComponent?>(null)}
    var dmOn by remember { mutableStateOf(prefs.getBoolean("dm",true)) }
    var current by remember { mutableStateOf<Film?>(null) }
    var playlist by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<LocalFilm>>(emptyList()) }
    var timeline by remember(current){mutableStateOf<Timeline?>(null)}
    var dmLabel by remember(current){mutableStateOf("")}
    val title=connection+"  ·  "+if(timeline!=null)"弹幕 ${timeline?.count} 条" else dmLabel
    var canPick by remember{mutableStateOf(room.host || room.guestEnabled)}
    var shelfAvailable by remember{mutableStateOf(false)}
    val browsing=playlist && canPick
    val empty=current==null
    LaunchedEffect(browsing){
        if(browsing){
            shelfAvailable=host.hasShelf()
            items=withContext(Dispatchers.IO){library(host.contentResolver)}
        }
    }
    LaunchedEffect(current,ready){
        val f=current?.takeIf{ready} ?: return@LaunchedEffect
        dmLabel=if(f.dmSize>0)"正在载入弹幕" else "无外挂弹幕"
        timeline=withContext(Dispatchers.IO){runCatching{loadTimeline(room,f,duration)}.getOrNull()}
        if(timeline==null && f.dmSize>0)dmLabel="弹幕读取失败"
    }
    val initialSub=timeline?.sharedSubtitle.takeIf{current?.uri==null}
    LaunchedEffect(current,initialSub){
        val f=current
        if(f?.uri!=null){
            side.captions.bind(f.uri,share={room.shareTrack(f,it)})
        }else{
            side.captions.bind(null,initialSub)
            f?.subtitles?.collect{change->
                if(change!=null){
                    val sub=withContext(Dispatchers.IO){runCatching{room.fetchTrack(f,change)}.getOrNull()}
                    if(f===room.film && change===f.subtitles.value && sub!=null)side.captions.bind(null,sub)
                }
            }
        }
    }
    val below=side.captions.below && side.captions.visible && side.captions.track!=null
    val subtitle=side.captions.track.takeIf{side.captions.visible}
    LaunchedEffect(dmBuffer,dmOn,timeline,subtitle,below,aspect,ready,current){
        val layer=dmEntity?:return@LaunchedEffect
        layer.enabled=false
        val surface=dmBuffer?.acquireSurface()?:return@LaunchedEffect
        val track=if(dmOn)timeline else null
        if(!ready || (track==null && subtitle==null))return@LaunchedEffect
        var last=-1
        val clock=dev.cxr.arc.OverlayClock()
        try{
            while(isActive && ready && surface.isValid){
                val begin=android.os.SystemClock.elapsedRealtime()
                val ms=clock.position(mp.currentPosition,playing,1f)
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
        catch(e:Exception){if(!surface.isValid)return@LaunchedEffect;Log.e("DuoCinema","overlay",e);dmLabel="弹幕显示失败"}
        finally{layer.enabled=false}
    }
    val scope=rememberCoroutineScope()
    val tracker=remember { HMDTrackingProvider() }
    LaunchedEffect(root,foreground,current,ready,browsing,zoom,distance,curve,aspect,showFriend){
        val anchor=root?:return@LaunchedEffect
        val id=current?.id?:return@LaunchedEffect
        if(!ready || browsing || !foreground)return@LaunchedEffect
        val shape=CinemaSurface(1,actualCurve,aspect,zoom/100f,distance/100f)
        try{
            while(isActive && room.connected && current?.id==id){
                val now=android.os.SystemClock.elapsedRealtime()
                headSeconds=((companion.headUntil-now+999)/1000).coerceIn(0,8).toInt()
                val busy=companion.update(carrier,tracker,controller,shape,id,showFriend,now)
                delay(if(busy)20L else 80L)
            }
        }finally{companion.stop();headSeconds=0}
    }
    val world=remember { Entity() }
    var base by remember { mutableStateOf<Quat?>(null) }
    var trim by remember { mutableIntStateOf(0) }
    var centering by remember { mutableStateOf<Job?>(null) }
    var hallAnchor by remember { mutableStateOf<Entity?>(null) }
    var offset by remember { mutableFloatStateOf(1f) }
    var headPitch by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(sideOpen,side.mover.fallback,sideEntity,gripEntity,sideWidth,base,foreground,offset){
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
        companion.stop();headSeconds=0
        val target=root ?: return
        centering?.cancel()
        centering=scope.launch {
            if(source=="system") delay(180)
            val pose=withTimeoutOrNull(1400){tracker.dataFlow.first().hmdPose}
                ?: tracker.latestData?.hmdPose
            if(pose==null){
                status="暂时无法定位，请再按居中"
                Log.w("DuoCinema","No pose: ${tracker.state}")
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
            Log.i("DuoCinema","center $source forward=$dot rightY=$flat")
        }
    }
    DisposableEffect(tracker){
        Log.i("DuoCinema","tracking ${tracker.start()}")
        onDispose {centering?.cancel();tracker.stop()}
    }
    LaunchedEffect(root){ if(root!=null)center("start") }
    val recenter=LocalSpatialContainerRecenterManager.current
    DisposableEffect(recenter){
        val listener=object:SpatialContainerRecenterListener{
            override fun onRecenter(){
                Log.i("DuoCinema","system recenter")
                center("system")
                visible=true;stamp++
            }
        }
        recenter.register(listener)
        Log.i("DuoCinema","recenter subscribed")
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
            Log.e("DuoCinema","screen update failed",e)
            curve=prefs.getInt("curve",1)
            status="银幕切换失败，保留原设置"
            return@LaunchedEffect
        }
        Log.i("DuoCinema","curve=$curve")
    }
    LaunchedEffect(visible,remote){ remote?.enabled=visible }
    dev.cxr.arc.Projection(carrier,shift,transform,dmTransform,hit,remote,zoom,distance,aspect,actualCurve,panelWidth,!ready,browsing,settings,screenDrag,below)
    var playbackSurface by remember { mutableStateOf<android.view.Surface?>(null) }
    LaunchedEffect(hall,distance,zoom){
        // Enlarge the 16 m backdrop with the screen, including its corners.
        hall?.room?.components?.get(TransformComponent::class.java)?.setScaleVector(Vector3(maxOf(1f,(distance+zoom*3f)/1350f)))
    }
    LaunchedEffect(hall,environment,current,playing,ready,playbackSurface){
        val h=hall ?: return@LaunchedEffect
        h.room.enabled=environment!=2
        if(environment!=0)h.light(FloatArray(3),1f)
        else if(playing && ready)playbackSurface?.let{h.follow(it)}
    }
    LaunchedEffect(stamp,playing,settings,dragging,playlist){
        if(playing && !dragging && !settings && !playlist){
            delay(4000);visible=false;settings=false;playlist=false
        }
    }
    fun seek(ms:Int){
        if(!ready) return
        position=ms.coerceIn(0,duration)
        sync.command("S $position")
        stamp++
    }
    var opening by remember{mutableStateOf(false)}
    fun publish(uri:Uri){
        if(!canPick || opening || room.closed)return
        opening=true;status=if(uri.isShelfStream())"正在连接番映电脑端，读取影片与弹幕…" else "正在打开影片…"
        scope.launch{
            try{withContext(Dispatchers.IO){room.publish(uri)}}
            catch(e:Exception){Log.e("DuoCinema","selection",e);status=if(uri.isShelfStream())"无法读取电脑影片，请检查番映服务或改选头显文件" else "无法读取影片，请重新选择"}
            finally{opening=false}
        }
    }
    val anime=remember(mp){dev.cxr.arc.AnimeMode(host,mp::reroute){playbackSurface=it}}
    LaunchedEffect(playing){anime.playback(playing)}
    val pan=remember(mp){dev.cxr.arc.PanMode(host)}
    pan.follow(host,current?.uri,anime,ready,playing,1f,stream){mp.currentPosition}
    fun act(cmd:String){
        stamp++
        visible=true
        when(cmd){
            "audioFailed" -> status="音轨暂不可用，请尝试其他音轨"
            "audioChanged" -> status=""
            "anime" -> anime.toggle()
            "pan" -> pan.cycle()
            "next" -> current?.let{room.advance(it.id)}
            "play" -> if(ready)sync.command(if(sync.wanted)"P 0" else "P 1")
            "away" -> host.leaveForPicker("away")
            "exit" -> host.leaveRoom()
            "back" -> seek(position-10000)
            "forward" -> seek(position+10000)
            "move" -> if(!browsing){
                val enable=!(settings && shift.moving)
                settings=enable;shift.moving=enable;playlist=false
            }
            "positionReset" -> shift.reset()
            "settings" -> {shift.moving=false;settings=!settings;playlist=false}
            "list","shelf","open" -> {sideOpen=!sideOpen;settings=false}
            "subToggle" -> side.captions.toggle()
            "subtitles" -> {sideOpen=true;settings=false;side.openCaptions()}
            "dm" -> {dmOn=!dmOn;prefs.edit().putBoolean("dm",dmOn).apply()}
            "retry" -> {current=null;sync.unload(false)}
            "pickFirst" -> if(items.isNotEmpty())publish(items.first().uri)
            "light" -> {environment=(environment+1)%3;prefs.edit().putInt("environment",environment).apply()}
            "left" -> rotateBy(trim+1)
            "right" -> rotateBy(trim-1)
            "level" -> rotateBy(0)
            "center" -> {center();settings=false}
            "drag" -> dragging=true
            "release" -> dragging=false
            "hide" -> {settings=false;playlist=false;visible=false}
            "mic" -> host.toggleMic()
            "friend" -> {showFriend=!showFriend;prefs.edit().putBoolean("friend",showFriend).apply()}
            "point" -> if(ready){
                companion.headUntil=if(headSeconds>0)0L else android.os.SystemClock.elapsedRealtime()+8000L
                if(companion.headUntil!=0L){settings=false;visible=false}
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
        val provider=controller
        var prev=0
        val sticks=dev.cxr.arc.ScreenSticks()
        var queued:String?=null
        val listener=ControllerTrackingProvider.ControllerActionListener { state ->
            val l=state.left;val r=state.right
            companion.grip.update(l.gripPressed,r.gripPressed)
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
    val history=remember(host){RoomProgress{id,sec,total->dev.cxr.arc.saveProgress(host,id,sec,total)}}
    fun checkpoint(flush:Boolean=true,ended:Boolean=false){
        if(!ready || current?.uri==null)return
        history.sample(if(ended)duration else if(ready)mp.currentPosition else position,duration,playing,android.os.SystemClock.elapsedRealtime(),flush,ended)
    }
    DisposableEffect(mp) {
        host.command={action(it)}
        host.onLeave={
            checkpoint()
            heldAdjustment=null
            if(ready && room.host)current?.let{room.pickerResume=it.id to mp.currentPosition}
            foreground=false;side.pause();companion.stop();sync.background(true)
        }
        host.onReturn={room.resumeStage();foreground=true;sync.background(false);visible=true;stamp++;if(sideOpen)side.resume()}
        onDispose {
            checkpoint()
            host.onLeave=null;host.onReturn=null;host.command=null
            mp.release();anime.reset(dispose=true);texture?.close()
            stream?.close()
        }
    }
    val videoTarget=texture
    val selectedFilm=current
    LaunchedEffect(videoTarget,selectedFilm) {
        val target=videoTarget ?: return@LaunchedEffect
        val f=selectedFilm ?: return@LaunchedEffect
        try {
            stream=if(f.uri!=null)null else RemoteMovie(room,f)
            val source=mp.probe(f.uri,stream)
            target.detach()
            val initial=target.select(source)
            val surface=checkNotNull(initial.acquireSurface()).also{playbackSurface=it}
            mp.open(target.input(host,source,surface),f.uri,stream,source,prepared={w,h->
                if(w>0 && h>0){
                    aspect=w.toFloat()/h
                }
                duration=mp.duration;status="";ready=true
                side.nowPlaying(if(f.uri!=null)f.progressId else "peer:"+f.id)
                val tex=target.confirm(w,h,source.mode){next->
                    mp.reroute(next);playbackSurface=next
                }
                anime.prepared(film,tex,playbackSurface?:surface,w,h,source.transfer==0&&mp.canEnhance,mp.viaVlc)
                sync.loaded()
                Log.i("DuoCinema","prepared ${w}x${h}")
            },buffer=sync::buffer,ended={
                if(current!==f)return@open
                checkpoint(ended=true)
                if(room.host){sync.command("P 0");sync.command("S 0")}
                visible=true
            },failed={e->
                Log.e("DuoCinema","decode",e)
                sync.error();ready=false;playing=false;visible=true;status=room.failure.ifBlank{if(f.uri?.isShelfStream()==true)"电脑串流失败，请检查番映连接后重试" else "播放失败，请重试或更换影片"}
            })
        } catch(e:Exception) { Log.e("DuoCinema","open",e);sync.error();visible=true;status="打开失败，请重试或更换影片" }
    }
    LaunchedEffect(sync) {
        while(isActive){
            canPick=room.host || room.guestEnabled
            val next=room.film
            if(next!=null && next!==current && !room.closed){
                checkpoint()
                history.select(if(next.uri!=null)next.progressId else null)
                side.nowPlaying(null)
                side.changed(next.id)
                sync.reset(next.id)
                if(room.host && next.startMs>0)sync.command("S "+next.startMs)
                room.pickerResume?.let{(id,ms)->
                    if(id==next.id && room.host){sync.command("P 0");sync.command("S $ms")}
                    room.pickerResume=null
                }
                ready=false;playing=false;status="加载影片…"
                position=0;duration=0;playlist=false;visible=true;settings=false;stamp++
                stream?.close();stream=null
                mp.reset();anime.reset()
                current=next
            }
            if(room.pickerMessage.isNotBlank()){
                status=room.pickerMessage;room.pickerMessage="";playlist=true;visible=true
            }
            if(room.nextNotice.isNotEmpty()){
                android.widget.Toast.makeText(host,room.nextNotice,android.widget.Toast.LENGTH_SHORT).show()
                room.nextNotice=""
            }
            sync.tick()
            if(!room.host && canPick && current==null && status=="已连接，等待房主选片")status="双方均可选片 · 点选片分享自己的视频"
            mic=room.mic
            if(ready){
                val nowPos=mp.currentPosition
                if((visible && kotlin.math.abs(nowPos-position)>=150) || kotlin.math.abs(nowPos-position)>=1000 || !mp.isPlaying)position=nowPos
                val was=playing
                playing=mp.isPlaying
                if(was && !playing && !sync.wanted)visible=true
            }
            checkpoint(flush=room.closed)
            connection=when{
                room.closed -> room.failure
                sync.peerError -> "对方播放失败，请更换影片"
                sync.waiting -> "等待双方就绪"
                current?.uri?.isShelfStream()==true -> "我的电脑串流"
                current!=null && current?.uri==null -> if(room.host)"访客供片" else "房主供片"
                current!=null -> "我的头显供片"
                room.host -> "房主"
                else -> "访客"
            }+if(mic){if(room.speaking)" · 麦克风开" else " · 语音连接中"}else ""
            if(sync.peerError)visible=true
            if(room.closed){side.web.evaluateJavascript("window.disconnected?.()",null);playing=false;visible=true;status=room.failure;mic=false;break}
            delay(80)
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
    }else Modifier.fillMaxSize().pointerInput(spatial,root,foreground,ready,browsing,zoom,distance,curve,aspect,current){
        val scene=spatial?:return@pointerInput
        if(root==null)return@pointerInput
        val anchor=carrier
        val shape=CinemaSurface(1,actualCurve,aspect,zoom/100f,distance/100f)
        val pinch=companion.pinch
        val down=mutableSetOf<Long>()
        // GazePinch is a system-targeted pointer. No raw eye/hand streams are opened.
        try{
            detectSpatialPointerEvent(host,TargetEntity.any()){ events->
                for(e in events){
                    val id=e.pointerId.value
                    val now=android.os.SystemClock.elapsedRealtime()
                    if(!e.pressed){
                        if(down.remove(id) && (!pinch.owns(id) || pinch.end(id,now)))action("show")
                        continue
                    }
                    if(e.targetedEntity!==hit && !pinch.owns(id))continue
                    if(down.add(id) && ready && foreground && !browsing &&
                        (e.kind==InteractionKind.GazePinch || e.kind==InteractionKind.RayBasedPinch)){
                        pinch.begin(id,now)
                    }
                    if(!pinch.owns(id))continue
                    val v=scene.convertPosition(Vector3(e.x,e.y,e.z),ViewCoordinateSpace.Local,scene.localSpatialCoordinateSpace)
                    val local=anchor.convertPositionFrom(v,world)
                    // Some input sources report only the view-plane x/y on drag.
                    // Recover depth by intersecting that line with the hit box.
                    val axis=anchor.convertRotationFrom(Quat(0f,0f,0f,1f),world).rotateVector(Vector3(0f,0f,1f))
                    val plane=distance/100f+.1f
                    val p=if(abs(local.z+plane)>.01f && abs(axis.z)>.05f){
                        val t=(-plane-local.z)/axis.z
                        Vector3(local.x+t*axis.x,local.y+t*axis.y,-plane)
                    }else local
                    val eye=tracker.latestData?.hmdPose?.position?.let{anchor.convertPositionFrom(it,null)}
                    // The collision plane is behind the curved movie. Reproject from
                    // the viewer through the contact, then keep the resulting UV.
                    pinch.move(id,eye?.let{shape.hit(it.x,it.y,it.z,p.x-it.x,p.y-it.y,p.z-it.z)})
                }
                false
            }
        }finally{pinch.clear()}
    }
    SpatialView(modifier=screenInput,attachments={
        AttachmentPanel("libraryCapture") { dev.cxr.arc.LibraryCapture(side.mover) }
        AttachmentPanel("library") {
            dev.cxr.arc.FloatingLibrary(side,side.mover)
        }
        AttachmentPanel("remote") {
            if(browsing && !room.closed) LibraryPanel(items,shelfAvailable,status,mic,{action(it)},{publish(it.uri)})
            else Deck({if(ready)mp.sounds() else emptyList()},pan.label,texture?.hdrOutput.orEmpty(),anime.label,anime.viaVlc,shift.moving,title,side.captions.visible,visible,playing,position,duration,status,
                zoom,distance,tilt,trim,curve,headSeconds,showFriend,mic,settings,canPick,current?.hasNext==true,environment,dmOn,timeline!=null,!ready && !empty && status.contains("失败"),{action(it)},{seek((it*duration).toInt())})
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
        }catch(e:Exception){Log.e("DuoCinema","overlay init",e)}
        try{
            val room=Hall()
            room.create(levelRoom)
            hall=room
        }catch(e:Exception){Log.w("DuoCinema","Room unavailable",e)}
        try{companion.create(carrier)}catch(e:Exception){Log.w("DuoCinema","companion unavailable",e)}
        Log.i("DuoCinema","stage ready")
    })
}
