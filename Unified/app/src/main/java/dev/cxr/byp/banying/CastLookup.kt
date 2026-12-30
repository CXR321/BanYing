package dev.cxr.byp.banying

import android.content.Context
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object CastLookup {
    private val cache=android.util.LruCache<String,String>(48)
    fun query(ctx:Context,kind:String,value:String,page:Int):JSONObject{
        require(page in 1..60 && value.length in 1..120)
        val key="images:$kind:$page:$value"
        cache.get(key)?.let{return JSONObject(it)}
        val fields="id coverImage{medium} title{native romaji english} startDate{year month day}"
        val q=when(kind){
            "search"->"Page(perPage:8){media(type:ANIME,search:"+JSONObject.quote(value)+",isAdult:false){$fields}}"
            "cast"->"Media(id:${value.toInt()},type:ANIME){$fields characters(page:$page,perPage:30,sort:[ROLE,RELEVANCE]){pageInfo{hasNextPage} edges{node{image{medium} name{native full}} voiceActors(language:JAPANESE){id name{native full}}}}}"
            "crew"->"Media(id:${value.toInt()},type:ANIME){$fields staff(page:$page,perPage:50,sort:RELEVANCE){pageInfo{hasNextPage} edges{role node{id name{native full}}}}}"
            "works"->"Staff(id:${value.toInt()}){staffMedia(type:ANIME,page:$page,perPage:50,sort:START_DATE_DESC){pageInfo{hasNextPage} edges{staffRole node{$fields type isAdult}}}}"
            "staff"->"Staff(id:${value.toInt()}){characterMedia(page:$page,perPage:40,sort:START_DATE_DESC){pageInfo{hasNextPage} edges{characters{name{native full}} node{$fields type isAdult}}}}"
            else->error("cast")
        }
        val file=java.io.File(ctx.cacheDir,"credits-"+java.util.UUID.nameUUIDFromBytes(key.toByteArray()))
        val saved=runCatching{JSONObject(file.readText())}.getOrNull()
        if(saved!=null && System.currentTimeMillis()-file.lastModified()<86400000L)return saved
        val link=Link.shared(ctx)
        val path="/state?cast=$kind&page=$page&value="+android.net.Uri.encode(value)
        val remote=runCatching{
            if(link.control!=null){
                val until=android.os.SystemClock.elapsedRealtime()+9300
                while(android.os.SystemClock.elapsedRealtime()<until && link.control!=null){
                    val answer=JSONObject(String(link.request(path,false)))
                    if(!answer.optBoolean("pending"))return@runCatching answer
                    Thread.sleep(250)
                }
            }
            null
        }.getOrNull()
        val result=remote?.optJSONObject("data")?:runCatching{
            if(remote?.optString("error")=="429")error("rate")
            val c=URL("https://graphql.anilist.co").openConnection() as HttpsURLConnection
            try{
                c.connectTimeout=3000;c.readTimeout=5000;c.doOutput=true;c.instanceFollowRedirects=false
                c.setRequestProperty("Content-Type","application/json")
                c.outputStream.use{it.write(JSONObject().put("query","{$q}").toString().toByteArray())}
                if(c.responseCode==429)error("rate")
                JSONObject(c.inputStream.bufferedReader().use{it.readText()}).getJSONObject("data").also{
                    require(it.optJSONObject(when(kind){"search"->"Page";"works","staff"->"Staff";else->"Media"})!=null)
                }
            }finally{c.disconnect()}
        }.getOrElse{
            return saved?:JSONObject().put("error",when{
                it.message=="rate"->"查询过于频繁，请稍后再试"
                remote?.has("error")==true->"电脑未能获取资料，请检查网络后重试"
                it is java.net.UnknownHostException->"头显无法解析 AniList 域名，请连接新版番映互联或更换网络"
                else->"未能连接 AniList，请检查网络后重试"
            })
        }
        cache.put(key,result.toString())
        runCatching{file.writeText(result.toString())}
        return result
    }
}
