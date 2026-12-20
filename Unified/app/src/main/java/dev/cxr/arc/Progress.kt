package dev.cxr.arc

import android.content.Context
import android.content.ContentValues
import android.net.Uri
import java.util.UUID
import org.json.JSONObject

private val writer=java.util.concurrent.Executors.newSingleThreadExecutor()
internal fun localKey(uri:Uri)="local:"+UUID.nameUUIDFromBytes(uri.toString().toByteArray())
internal fun localHistory(ctx:Context,uri:Uri):JSONObject?=
    ctx.getSharedPreferences("localProgress",0).getString(localKey(uri),null)?.let{JSONObject(it)}
internal fun localResume(ctx:Context,uri:Uri):Int{
    val row=localHistory(ctx,uri)?:return 0
    return row.optInt("sec").takeIf{it<row.optInt("total")*.98}?:0
}
internal fun saveProgress(context:Context,id:String,sec:Int,total:Int){
    if(total<=0 || sec !in 1..total)return
    val ctx=context.applicationContext
    if(id.startsWith("local:")){
        val row=JSONObject().put("at",System.currentTimeMillis()).put("sec",sec).put("total",total)
        ctx.getSharedPreferences("localProgress",0).edit().putString(id,row.toString()).apply()
        return
    }
    if(!id.matches(Regex("([a-f0-9]{8}|[a-f0-9-]{36})(:test)?")))return
    writer.execute{
        try{
            val values=ContentValues().apply{put("id",id);put("sec",sec);put("total",total)}
            check(ctx.contentResolver.update(Uri.parse("content://dev.cxr.byp.banying.progress/history"),values,null,null)==1)
        }catch(e:Exception){android.util.Log.w("BanYing","progress unavailable",e)}
    }
}
