package dev.cxr.duo.platform
import android.os.Bundle
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    var sideLibrary:dev.cxr.byp.banying.LibraryWindow?=null
    override fun onActivityResult(code:Int,result:Int,data:android.content.Intent?){
        super.onActivityResult(code,result,data)
        if(code==31 && result==RESULT_OK)sideLibrary?.file(data?.data)
    }
    var command:((String)->Unit)?=null
    private var session:dev.cxr.duo.Room?=null
    fun leaveRoom(){
        session?.close()
        startActivity(android.content.Intent(this,dev.cxr.byp.banying.Home::class.java))
        finish()
    }
    fun leaveForPicker(cmd:String){
        startActivity(android.content.Intent(this,dev.cxr.byp.banying.Home::class.java))
        finish()
    }
    fun hasShelf()=runCatching {
        if(!java.io.File(filesDir,"pair.p12").isFile)return false
        val pkg="dev.cxr.byp.banying"
        val pm=packageManager
        checkSelfPermission("dev.cxr.byp.banying.PROGRESS")==android.content.pm.PackageManager.PERMISSION_GRANTED &&
            pm.checkSignatures(packageName,pkg)==android.content.pm.PackageManager.SIGNATURE_MATCH &&
            pm.getActivityInfo(android.content.ComponentName(pkg,"$pkg.Shelf\$Pick"),0).enabled
    }.getOrDefault(false)
    var onLeave: (() -> Unit)? = null
    var onReturn:(()->Unit)?=null
    fun toggleMic(){
        val room=dev.cxr.duo.Room.active ?: return
        if(room.mic)room.mic=false
        else if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED)room.mic=true
        else requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),18)
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,names,results)
        if(code==18 && results.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED)dev.cxr.duo.Room.active?.mic=true
    }
    override fun onResume(){super.onResume();session?.resumeStage();onReturn?.invoke()}
    override fun onPause() {
        onLeave?.invoke()
        if(current===this)session?.suspendStage()
        super.onPause()
    }
    companion object { var current: LaunchActivity? = null }
    override fun onCreate(savedInstanceState: Bundle?) {
        session=dev.cxr.duo.Room.active
        session?.resumeStage()
        current = this
        super.onCreate(savedInstanceState)
    }
    override fun onDestroy() {
        if (current === this) {current = null;if(!isChangingConfigurations)session?.suspendStage()}
        super.onDestroy()
    }
}
