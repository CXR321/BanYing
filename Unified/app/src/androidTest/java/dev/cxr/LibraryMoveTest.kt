package dev.cxr.byp.banying
import org.junit.Test
import dev.cxr.duo.Room
import dev.cxr.duo.platform.LaunchActivity
class LibraryMoveTest {
 @Test fun room(){
   val inst=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
   val ctx=inst.targetContext
   val room=Room(ctx,true).listen()
   val guest=Room(ctx)
   var host:LaunchActivity?=null
   try{
    guest.join(room.invite)
    Thread.sleep(500)
    Room.active=room
    val h=inst.startActivitySync(android.content.Intent(ctx,LaunchActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as LaunchActivity
    host=h
    for(i in 1..100){if(h.sideLibrary!=null)break;Thread.sleep(100)}
    val web=checkNotNull(h.sideLibrary).web
    for(i in 1..100){if(web.height>0)break;Thread.sleep(100)}
    Thread.sleep(1800)
    inst.runOnMainSync{
        val mover=checkNotNull(h.sideLibrary).mover
        val original=mover.location
        val root=generateSequence<android.view.View>(web){it.parent as? android.view.View}
            .first{it.javaClass.simpleName=="AndroidComposeView"}
        val w=root.width.toFloat()
        val y=root.height*700f/720
        android.util.Log.i("LibraryMove","root=$w x ${root.height} web=${web.width} x ${web.height}")
        check(web.height*1000==web.width*680)
        val start=android.os.SystemClock.uptimeMillis()
        fun touch(action:Int,x:Float,dy:Float=0f){
            val e=android.view.MotionEvent.obtain(start,android.os.SystemClock.uptimeMillis(),action,w*x,y+w*dy,0)
            val handled=root.dispatchTouchEvent(e)
            android.util.Log.i("LibraryMove","event=$action handled=$handled pos=${mover.location}")
            e.recycle()
        }
        touch(0,.54f)
        touch(2,.59f,-.02f)
        touch(2,.64f,-.04f)
        touch(1,.64f,-.04f)
        check(mover.location.yaw<original.yaw && mover.location.pitch!!>mover.automaticPitch)
        touch(0,.334f)
        touch(1,.334f)
        check(mover.location.radius<original.radius)
        touch(0,.72f)
        touch(1,.72f)
        check(mover.location==original)
    }
   }finally{inst.runOnMainSync{host?.finish()};Thread.sleep(700);guest.close();room.close()}
 }
}
