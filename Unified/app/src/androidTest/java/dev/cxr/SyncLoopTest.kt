package dev.cxr
import dev.cxr.duo.*
import android.os.SystemClock.elapsedRealtime
import org.junit.Test
import kotlin.math.abs

class SyncLoopTest {
    private class Clock:Playback{
        var at=0L
        var position=0
        var rate=1f
        var changes=0
        var seeks=0
        override var isPlaying=false
        override val duration=600000
        override val currentPosition get()=position+if(isPlaying)((elapsedRealtime()-at)*rate).toInt() else 0
        override fun start(){at=elapsedRealtime();isPlaying=true}
        override fun pause(){position=currentPosition;isPlaying=false}
        override fun seek(ms:Int){seeks++;position=ms;at=elapsedRealtime()}
        override fun speed(value:Float){changes++;position=currentPosition;at=elapsedRealtime();rate=value}
    }
    @Test fun twoPeers(){
        val ctx=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val h=Room(ctx,true).listen()
        val g=Room(ctx)
        try{
            g.join(h.invite)
            val a=Clock();val b=Clock()
            val host=Sync(h,a);val guest=Sync(g,b)
            for(s in listOf(host,guest)){s.reset(1);s.loaded()}
            fun advance(ms:Long){
                val end=elapsedRealtime()+ms
                var i=0
                while(elapsedRealtime()<end){
                    host.tick()
                    if(i++%5!=2)guest.tick()
                    Thread.sleep(40)
                }
                check(g.connected && h.connected)
            }
            advance(3000)
            check(a.isPlaying&&b.isPlaying&&b.changes==0)
            guest.command("P 0");advance(600)
            check(!a.isPlaying&&!b.isPlaying)
            val beforeSeek=b.seeks
            guest.command("S 60000");advance(600)
            check(abs(b.currentPosition-60000)<40)
            host.command("P 1");advance(1200)
            guest.buffer(true);advance(80);guest.buffer(false);advance(400)
            check(a.isPlaying&&b.isPlaying)
            guest.buffer(true);advance(700)
            check(!a.isPlaying&&!b.isPlaying)
            guest.buffer(false);advance(700)
            val initial=abs(a.currentPosition-b.currentPosition)
            advance(8500)
            val gap=abs(a.currentPosition-b.currentPosition)
            android.util.Log.i("DuoLoop","gap="+gap+" changes="+b.changes+" seeks="+b.seeks)
            check(a.isPlaying&&b.isPlaying&&gap<180&&gap<=initial+15&&b.changes<=2&&b.seeks==beforeSeek+1)
        }finally{g.close();h.close()}
    }
}
