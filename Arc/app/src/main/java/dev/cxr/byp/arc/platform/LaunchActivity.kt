package dev.cxr.byp.arc.platform
import android.os.Bundle
import android.net.Uri
import android.content.Intent
import android.content.Context
import android.provider.DocumentsContract
import android.view.KeyEvent
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    var onVideos: ((List<Uri>)->Unit)? = null
    var onFile: ((Intent)->Unit)? = null
    var onFolder: ((Boolean)->Unit)? = null
    private fun folderIntent()=Intent().setClassName("dev.cxr.byp.banying","dev.cxr.byp.banying.Watch\$Folder")
    private val folder=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
        onFolder?.invoke(it.resultCode==RESULT_OK)
    }
    fun requestFolder(){
        try{folder.launch(folderIntent())}catch(e:RuntimeException){onFolder?.invoke(false)}
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        if(intent.data?.scheme=="content"){
            setIntent(intent)
            val clips=intent.clipData
            if(!intent.hasExtra("episodes")&&clips!=null&&clips.itemCount>1)
                onVideos?.invoke((0 until clips.itemCount).mapNotNull{clips.getItemAt(it).uri}.filter{it.scheme=="content"})
            else onFile?.invoke(intent)
        }
    }
    var command: ((String)->Unit)? = null
    private var picking=false
    private val picker=registerForActivityResult(object:ActivityResultContracts.OpenMultipleDocuments(){
        override fun createIntent(context:Context,input:Array<String>):Intent {
            val directory=DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents","primary:Download/番映")
            return super.createIntent(context,input).apply {
                type="video/*"
                putExtra(DocumentsContract.EXTRA_INITIAL_URI,directory)
                addCategory(Intent.CATEGORY_OPENABLE)
            }
        }
    }){ items ->
        picking=false
        Log.i("BanYingCinema","picker result count=${items.size}")
        onVideos?.invoke(items.filter{it.scheme=="content"}.distinct())
    }
    fun openVideos(){
        if(picking)return
        try{
            startActivity(folderIntent().putExtra("browse",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }catch(e:RuntimeException){Log.w("BanYingCinema","Using direct picker",e)}
        picking=true
        try {
            Log.i("BanYingCinema","opening system picker in Download/番映")
            picker.launch(arrayOf("video/*","application/x-matroska"))
        } catch(e:RuntimeException) {
            picking=false
            Log.w("BanYingCinema","picker unavailable",e)
            onVideos?.invoke(emptyList())
            android.widget.Toast.makeText(this,"请在文件管理器中选择视频，用番映曲幕打开",android.widget.Toast.LENGTH_LONG).show()
        }
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        val key=when(event.keyCode){
            KeyEvent.KEYCODE_O -> "open"
            KeyEvent.KEYCODE_C -> "center"
            KeyEvent.KEYCODE_V -> "cycleCurve"
            KeyEvent.KEYCODE_Z -> "cycleSize"
            KeyEvent.KEYCODE_SPACE,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "play"
            else -> return super.dispatchKeyEvent(event)
        }
        if(command==null)return super.dispatchKeyEvent(event)
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0)command?.invoke(key)
        return true
    }
    var onLeave: (() -> Unit)? = null
    override fun onPause() {
        onLeave?.invoke()
        super.onPause()
    }
    companion object { var current: LaunchActivity? = null }
    override fun onCreate(state: Bundle?) {
        current = this
        super.onCreate(state)
    }
    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }
}
