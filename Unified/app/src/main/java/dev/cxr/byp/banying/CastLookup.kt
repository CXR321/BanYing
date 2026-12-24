package dev.cxr.byp.banying

import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object CastLookup {
    private val cache=android.util.LruCache<String,String>(32)
    fun query(kind:String,value:String,page:Int):JSONObject{
        require(page in 1..60 && value.length in 1..120)
        val key="$kind:$page:$value"
        cache.get(key)?.let{return JSONObject(it)}
        val fields="id title{native romaji english} startDate{year month day}"
        val q=when(kind){
            "search"->"Page(perPage:8){media(type:ANIME,search:"+JSONObject.quote(value)+",isAdult:false){$fields}}"
            "cast"->"Media(id:${value.toInt()},type:ANIME){characters(page:$page,perPage:50,sort:ROLE){pageInfo{hasNextPage} edges{node{name{native full}} voiceActors(language:JAPANESE){id name{native full}}}}}"
            "staff"->"Staff(id:${value.toInt()}){characterMedia(type:ANIME,page:$page,perPage:50,sort:START_DATE_DESC){pageInfo{hasNextPage} edges{characters{name{native full}} node{$fields isAdult}}}}"
            else->error("cast")
        }
        val c=URL("https://graphql.anilist.co").openConnection() as HttpsURLConnection
        try{
            c.connectTimeout=5000;c.readTimeout=9000;c.doOutput=true;c.instanceFollowRedirects=false
            c.setRequestProperty("Content-Type","application/json")
            c.outputStream.use{it.write(JSONObject().put("query","{$q}").toString().toByteArray())}
            val result=JSONObject(c.inputStream.bufferedReader().use{it.readText()}).getJSONObject("data")
            cache.put(key,result.toString())
            return result
        }finally{c.disconnect()}
    }
}
