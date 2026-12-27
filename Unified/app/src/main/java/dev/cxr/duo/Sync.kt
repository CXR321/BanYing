package dev.cxr.duo

import android.media.MediaPlayer
import android.os.SystemClock.elapsedRealtime
import kotlin.math.abs

// Called only on the playback thread. Only the host publishes a timeline.
// Local source changes and buffering suspend the shared clock without changing play intent.
class Sync(private val room:Room,private val player:Playback){
    constructor(room:Room,mp:MediaPlayer):this(room,object:Playback{
        override val currentPosition get()=mp.currentPosition
        override val duration get()=mp.duration
        override val isPlaying get()=mp.isPlaying
        override fun start()=mp.start()
        override fun pause()=mp.pause()
        override fun seek(ms:Int)=mp.seekTo(ms.toLong(),MediaPlayer.SEEK_CLOSEST)
        override fun speed(value:Float){mp.playbackParams=mp.playbackParams.setSpeed(value)}
    })
    private var ready=false
    private var buffering=false
    private var peerReady=false
    private var remoteRunning=false
    private var revision=0L
    private var applied=-1L
    private var pending:Int?=null
    private val timeline=GuestTimeline()
    private val pace=AudioPace()
    private val gate=BufferGate()
    private var rate=1f
    private var target=0
    private var received=0L
    private var lastUpdate=0L
    private val drift=DriftGuard()
    private var seekAt=0L
    private var pausedBySystem=false
    private var lastReady:Boolean?=null
    var wanted=false
        private set
    val waiting get()=wanted && (!ready || buffering || !peerReady)
    private var sentReadyAt=0L
    var peerError=false
        private set
    fun error(){unload(false);signal("E")}
    private var generation=0
    fun reset(id:Int){
        timeline.clear();gate.signal(false,0);generation=id;peerError=false;ready=false;buffering=false;peerReady=false;remoteRunning=false
        drift.reset();revision=0;applied=-1;pending=null;target=0;received=0;lastUpdate=0;seekAt=0
        wanted=room.host;lastReady=null
    }
    private fun signal(s:String){if(generation>0)room.send("$generation:$s")}
    fun loaded(){
        ready=true;buffering=false;applied=-1;rate=pace.reset();gate.signal(false,0)
        lastReady=null;lastUpdate=0
    }
    fun unload(save:Boolean=true){
        if(save && ready && room.host)target=player.currentPosition
        ready=false;buffering=false
        if(!room.host)signal("R 0")
        lastReady=null;lastUpdate=0
    }
    fun buffer(value:Boolean){
        gate.signal(value,elapsedRealtime())
    }
    fun background(value:Boolean){
        pausedBySystem=value;lastUpdate=0;drift.reset()
        if(value){
            room.mic=false
            if(ready && player.isPlaying)player.pause()
            android.util.Log.i("DuoSync","background")
            tick()
        }
    }
    fun command(s:String){
        if(s.startsWith("P ") || s.startsWith("S "))android.util.Log.i("DuoSync","command $s host=${room.host}")
        if(!room.host){signal(s);return}
        when{
            s=="P 0" -> wanted=false
            s=="P 1" -> wanted=true
            s=="R 1" -> peerReady=true
            s=="R 0" -> peerReady=false
            s.startsWith("S ") -> {
                pending=s.drop(2).toIntOrNull()?.coerceAtLeast(0) ?: return
                revision++
            }
            else -> return
        }
        lastUpdate=0
    }
    private fun receive(s:String,now:Long){
        if(s=="E"){peerError=true;return}
        if(room.host){if(s=="R 1")peerError=false;command(s);return}
        val a=s.split(" ")
        if(a.size!=6 || a[0]!="T")return
        val rev=a[1].toLongOrNull() ?: return
        if(rev<revision)return
        target=a[2].toIntOrNull()?.coerceAtLeast(0) ?: return
        revision=rev;wanted=a[3]=="1";remoteRunning=a[4]=="1";peerReady=a[5]=="1"
        if(peerReady)peerError=false
        timeline.accept(target,now,room.latency,remoteRunning,revision)
        received=now
    }
    fun tick(){
        while(true){
            val packet=room.pollControl() ?: break
            val msg=packet.message
            if(msg.startsWith("$generation:"))receive(msg.substringAfter(":"),packet.arrival)
        }
        val now=elapsedRealtime()
        if(generation==0)return
        val stalled=gate.stalled(now)
        if(stalled!=buffering){
            buffering=stalled;lastUpdate=0;drift.reset()
            android.util.Log.i("DuoSync","buffer=$stalled host="+room.host)
        }
        val available=ready && !buffering && !pausedBySystem && room.connected
        if(!room.host && (lastReady!=available || now-sentReadyAt>2500)){
            sentReadyAt=now
            signal(if(available)"R 1" else "R 0")
            lastReady=available
        }
        val run=available && if(room.host)wanted && peerReady else remoteRunning
        if(ready){
            if(!run && player.isPlaying)player.pause()
            val pos=player.currentPosition
            val desired=if(room.host)pending ?: if(applied<0)target else pos
                else timeline.position(now)
            val to=desired.coerceIn(0,(player.duration-1).coerceAtLeast(0))
            val gap=abs(pos-to)
            // A stopped clock during rebuffering isn't a seek request.
            val correct=!room.host && drift.correct(now,received,seekAt,available && peerReady,run,wanted,gap)
            if((applied!=revision && (room.host || received>0 && now-received<900)) || correct){
                drift.reset()
                if(gap>35){
                    if(room.host)target=to
                    android.util.Log.i("DuoSync","seek $pos->$to rev=$revision correction=$correct")
                    player.seek(to)
                    seekAt=now
                }
                applied=revision;pending=null
            }
            if(!room.host){
                val speed=if(run && applied==revision && now-seekAt>1200)pace.update(now,received,to-pos) else pace.reset()
                if(rate!=speed && (run || player is RoomPlayer))runCatching{
                    player.speed(speed)
                    rate=speed
                    android.util.Log.i("DuoSync","audio pace="+speed+" offset="+(to-pos))
                }
            }
            if(run && !player.isPlaying)player.start()
            if(room.host && now-seekAt>=220)target=player.currentPosition
        }
        if(room.host && now-lastUpdate>=240){
            signal("T $revision $target "+bit(wanted)+" "+bit(run)+" "+bit(available))
            lastUpdate=now
        }
    }
    private fun bit(v:Boolean)=if(v)1 else 0
}
