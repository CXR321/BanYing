package dev.cxr.byp.banying

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.util.Base64
import android.util.Log
import android.graphics.*
import androidx.compose.runtime.*
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.ssa.SsaParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import kotlinx.coroutines.*
import org.json.*
import java.nio.charset.Charset
import java.util.UUID
import dev.cxr.arc.videoName

internal const val MAX_SUB_BYTES=8*1024*1024
private const val MAX=MAX_SUB_BYTES
private val ext=Regex("(?i)[.](ass|ssa|srt|vtt)$")
private data class Choice(val id:String,val name:String,val uri:Uri?=null)
private fun uid(s:String)=UUID.nameUUIDFromBytes(s.toByteArray()).toString()
private fun remote(ctx:Context,id:String,pick:String):JSONObject{
    val link=Link.shared(ctx)
    if(!id.matches(Regex("[a-f0-9-]{36}|[a-f0-9]{8}")))return JSONObject()
    for(i in 0 until 40){if(link.control!=null)break;Thread.sleep(100)}
    if(link.control==null || !JSONObject(String(link.request("/state",false))).optBoolean("subtitles"))return JSONObject()
    require(pick=="auto" || pick.matches(Regex("[a-f0-9-]{36}")))
    return JSONObject(String(link.request("/subtitle?id=$id&pick=$pick",false)))
}

private fun part(s:String):String{
    val clean=java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC).lowercase()
        .replace(Regex("""[【\[][^】\]]*[】\]]""")){m->" "+(m.value.drop(1).dropLast(1).takeIf{it.length in 1..3&&it.all(Char::isDigit)}?:"")+" "}
    val m=Regex("""(?i)^(.*?)(?:(?:s(\d{1,2})[ ._-]*)?(ep?|sp|ova|oad|op|ed|第)[ ._-]*|[\s._-]+)(\d{1,3})(?!\d)(?:[话集話]|$|[\s._「(-])""").find(clean)?:return ""
    val title=m.groupValues[1].replace(Regex("""[ ._-](19|20)\d\d\s*$"""),"").replace(Regex("""[^\p{L}\p{N}]"""),"")
    val type=m.groupValues[3].let{if(it in listOf("","e","ep","第"))"ep" else it}
    return if(title.isEmpty()||Regex("creditless|promotionclip|trailer|bonus|特典").containsMatchIn(title))"" else listOf(title,m.groupValues[2].toIntOrNull()?:0,type,m.groupValues[4].toInt()).joinToString("|")
}
private fun localFiles(ctx:Context,video:Uri,name:String):List<Choice>{
    val cr=ctx.contentResolver
    val found=linkedMapOf<String,Choice>()
    val stem=name.substringBeforeLast('.')
    val link=Link.shared(ctx)
    if(stem.matches(Regex(".*-[0-9a-f]{8} 原片"))){
        link.scan()
        for((n,u) in link.files)if(ext.containsMatchIn(n)&&n.startsWith("$stem.",true))found[n]=Choice(uid(u.toString()),n,u)
    }
    val parent=runCatching{
        if(Docs.isDocumentUri(ctx,video))Docs.getDocumentId(video).substringBeforeLast('/').substringAfter(':')
        else cr.query(video,arrayOf("relative_path"),null,null,null)?.use{if(it.moveToFirst())it.getString(0)?.trimEnd('/') else null}
    }.getOrNull()
    for(grant in cr.persistedUriPermissions.filter{it.isReadPermission&&Docs.isTreeUri(it.uri)}){
        runCatching{
            val id=Docs.getTreeDocumentId(grant.uri)
            if(parent==null||id.substringAfter(':').trimEnd('/')!=parent)return@runCatching
            val root=Docs.buildChildDocumentsUriUsingTree(grant.uri,id)
            cr.query(root,arrayOf("document_id","_display_name","_size"),null,null,null)?.use{c->
                while(c.moveToNext()){
                    val n=c.getString(1)?:continue
                    if(!ext.containsMatchIn(n)||c.getLong(2)>MAX)continue
                    val u=Docs.buildDocumentUriUsingTree(grant.uri,c.getString(0))
                    found[n]=Choice(uid(u.toString()),n,u)
                }
            }
        }
    }
    return found.values.sortedByDescending{score(stem,it.name)}
}
private val releaseYear=Regex("""(?i)^(.+?)[ ._-]+(?:\(|\[)?((?:19|20)\d{2})[)\]]?(?=$|[ ._-]+(?:480|576|720|1080|1440|2160|4320)[pi]\b)""")
private fun movieKey(stem:String):String?{
    val m=releaseYear.find(java.text.Normalizer.normalize(stem,java.text.Normalizer.Form.NFKC))?:return null
    val title=m.groupValues[1].lowercase()
    if(Regex("""\bs\d{1,2}e\d+|第\d+[话集]""").containsMatchIn(title))return null
    return title.replace(Regex("""[\s._-]+"""),"")+":"+m.groupValues[2]
}
private fun episodeRank(a:String,b:String):Int{
    val left=part(a)
    val right=part(b)
    if(left.isEmpty()||right.isEmpty())return 0
    if(left==right)return 50
    val x=left.substringBefore('|')
    val y=right.substringBefore('|')
    if(left.substringAfter('|')!=right.substringAfter('|')||x.length<10||x.length!=y.length)return 0
    val i=x.indices.singleOrNull{x[it]!=y[it]}?:return 0
    return if(x[i] in 'a'..'z'&&y[i] in 'a'..'z')40 else 0
}
private val chineseTag=Regex("""(?:^|[^a-z])(?:sc|tc|chs|cht|chi|zho|zh|chinese|gb|big5)(?![a-z])|简体|简中|繁体|繁中|中文|中字|中日|日中|簡體|繁體|chs[j&]|cht[j&]""",RegexOption.IGNORE_CASE)
private val japaneseTag=Regex("""(?:^|[^a-z])(?:ja|jp|jpn|jap|japanese)(?![a-z])|中日|日中|日语|日文|日語|日本語|ch[st]jp""",RegexOption.IGNORE_CASE)
private val englishTag=Regex("""(?:^|[^a-z])(?:en|eng|english)(?![a-z])|英文|英语""",RegexOption.IGNORE_CASE)
private val simplifiedTag=Regex("""(?:^|[^a-z])sc(?![a-z])|chs|hans|zh[-_.]?cn|简体|简中|簡體""",RegexOption.IGNORE_CASE)
internal fun languageRank(label:String):Int{
    val ja=japaneseTag.containsMatchIn(label)
    if(chineseTag.containsMatchIn(label))return (if(ja)6 else 4)+(if(simplifiedTag.containsMatchIn(label))1 else 0)
    return if(ja||englishTag.containsMatchIn(label))0 else 1
}
// Inspect dialogue only, excluding ASS style names and drawing commands.
internal fun sampleRank(text:String):Int{
    var chinese=0
    var kana=0
    for(line in text.lineSequence()){
        val body=if(line.startsWith("Dialogue:",true))line.split(',',limit=10).getOrNull(9)?:continue
            else if(':' in line||line.startsWith("["))continue else line
        for(part in body.split("\\N")){
            if(part.any{it in 'ぁ'..'ヿ'})kana++
            else if(part.count{it in '一'..'鿿'}>=2)chinese++
        }
    }
    return if(chinese>=6&&chinese*4>=kana){if(kana>=6)6 else 4}else 1
}
internal fun sideRank(stem:String,name:String):Int{
    val sub=name.substringBeforeLast('.')
    return languageRank(if(sub.startsWith(stem,true))sub.drop(stem.length) else sub)
}
internal fun score(stem:String,name:String):Int{
    val sub=name.substringBeforeLast('.')
    val a=movieKey(stem)
    val b=movieKey(sub)
    val rank=when{
        stem.equals(sub,true)->100
        sub.startsWith("$stem.",true)->80
        a!=null&&b!=null->if(a==b)65 else 0
        else->episodeRank(stem,sub)
    }
    if(rank==0)return 0
    return (if(rank>=80)1000 else 0)+100*sideRank(stem,name)+rank+(if(sub.contains(".default.",true))1 else 0)
}
private fun selected(ctx:Context,uri:Uri,pick:String):JSONObject{
    if(uri.pathSegments.firstOrNull()=="stream"&&uri.authority==ctx.packageName+".progress")
        return remote(ctx,uri.pathSegments[1],pick)
    val name=videoName(ctx.contentResolver,uri)
    val list=localFiles(ctx,uri,name)
    val auto=list.firstOrNull()?.takeIf{score(name.substringBeforeLast('.'),it.name)>0 || (list.size==1 && movieKey(it.name.substringBeforeLast('.'))==null && part(name.substringBeforeLast('.')).isEmpty())}
    val chosen=if(pick=="auto")auto else list.find{it.id==pick}
    val result=JSONObject().put("auto",auto?.id.orEmpty()).put("files",JSONArray().apply{
        for(item in list)put(JSONObject().put("name",item.name).put("id",item.id))
    })
    var priority=auto?.let{sideRank(name.substringBeforeLast('.'),it.name)}?:-1
    if(chosen!=null){
        val data=ctx.contentResolver.openInputStream(checkNotNull(chosen.uri))!!.use{it.readNBytes(MAX+1)}
        require(data.size<=MAX)
        if(chosen==auto&&priority==1)priority=sampleRank(decodeText(data.copyOf(minOf(data.size,65536)),chosen.name))
        result.put("name",chosen.name).put("content",Base64.encodeToString(data,Base64.NO_WRAP))
    }
    if(name.endsWith(".mkv",true))runCatching{LocalMkv.add(ctx,uri,pick,result,priority)}.onFailure{Log.w("BanSub","MKV subtitles",it)}
    return result
}
private fun decodeText(raw:ByteArray,name:String=""):String{
        val utf=String(raw,Charsets.UTF_8)
        return when{
            raw.size>=2 && (raw[0].toInt()==-1&&raw[1].toInt()==-2||raw[0].toInt()==-2&&raw[1].toInt()==-1)->String(raw,Charsets.UTF_16)
            '\uFFFD' in utf->String(raw,Charset.forName(when(name.substringBeforeLast('.').substringAfterLast('.').lowercase()){
                "tc","cht","zh-tw","zh-hant","繁中","繁体"->"Big5"
                "ja","jp","jpn"->"Shift_JIS"
                else->"GB18030"
            }))
            else->utf
        }.removePrefix("\uFEFF")
}
// Only the selected track goes to the other viewer, never the folder listing.
fun attachSubtitle(ctx:Context,uri:Uri,dm:ByteArray?):ByteArray?=runCatching{
    val pick=ctx.getSharedPreferences("subtitle_choices",0).getString(uid(uri.toString()),"auto")?.takeUnless{it=="off"}?:"auto"
    val sub=selected(ctx,uri,pick).takeIf{it.has("content") || pick=="auto"}?:selected(ctx,uri,"auto")
    if(!sub.has("content"))return dm
    val json=if(dm!=null)JSONObject(String(dm)) else JSONObject().put("rows",JSONArray()).put("font",40).put("opacity",90).put("duration",7000).put("bottom",20)
    packSharedTrack(json,sub)?:dm
}.getOrNull()?:dm

// Retain ASS resolution, styles and override tags. Do not share comments,
// editor paths, attachments or the local list of subtitle files.
internal fun packSharedTrack(json:JSONObject,sub:JSONObject):ByteArray?{
    val name=sub.getString("name").substringAfterLast('/').substringAfterLast('\\')
    val data=if(name.substringAfterLast('.').lowercase() in listOf("ass","ssa")){
        var section=""
        val script=decodeText(Base64.decode(sub.getString("content"),Base64.DEFAULT))
            .lineSequence().map{it.trimStart()}.filter{line->
                if(line.startsWith("["))section=line.trim().lowercase()
                val field=line.substringBefore(':').trim().lowercase()
                when(section){
                    "[script info]"->field in setOf(section,"scripttype","playresx","playresy","layoutresx","layoutresy","wrapstyle","scaledborderandshadow","ycbcr matrix","kerning","timer","collisions")
                    "[v4 styles]","[v4+ styles]","[v4++ styles]"->field in setOf(section,"format","style")
                    "[events]"->field in setOf(section,"format","dialogue")
                    else->false
                }
            }.joinToString("\n")
        Base64.encodeToString(script.toByteArray(),Base64.NO_WRAP)
    }else sub.getString("content")
    val track=JSONObject().put("name",name).put("content",data)
    json.put("externalSub",track)
    val bytes=json.toString().toByteArray()
    if(bytes.size<=8388608)return bytes
    // Drop excess comments before dropping the subtitle.
    val rows=json.getJSONArray("rows")
    if(rows.length()>0){
        val n=rows.length()/2
        json.put("rows",JSONArray().apply{for(i in 0 until n)put(rows.get(i))})
        val smaller=json.toString().toByteArray()
        if(smaller.size<=8388608)return smaller
        return json.put("rows",JSONArray()).toString().toByteArray().takeIf{it.size<=8388608}
    }
    return null
}

class Captions(private val ctx:Context){
    private val prefs=ctx.getSharedPreferences("subtitle_choices",0)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var job:Job?=null
    private var source:Uri?=null
    private var incoming:JSONObject?=null
    private var key=""
    @Volatile private var info=JSONObject()
    var track by mutableStateOf<CaptionTrack?>(null)
        private set
    var visible by mutableStateOf(true)
        private set
    var below by mutableStateOf(prefs.getBoolean("belowScreen",false))
        private set
    fun toggle(){ visible=!visible }
    fun status()=JSONObject(info.toString()).put("visible",visible).put("below",below)
    fun dispose(){scope.cancel();track?.close()}
    private var onSelection:((ByteArray)->Unit)?=null
    fun bind(uri:Uri?,shared:JSONObject?=null,share:((ByteArray)->Unit)?=null){
        onSelection=share
        job?.cancel();track?.close();source=uri;incoming=shared;track=null
        key=uri?.let{uid(it.toString())}.orEmpty()
        choose(prefs.getString(key,"auto")?.takeUnless{it=="off"}?:"auto",false)
    }
    fun choose(pick:String,save:Boolean=true){
        if(pick=="below"){below=!below;prefs.edit().putBoolean("belowScreen",below).apply();return}
        if(pick=="off"||pick=="show"){visible=pick=="show";return}
        if(save)visible=true
        job?.cancel()
        val uri=source
        val shared=incoming
        val publish=onSelection.takeIf{save && uri!=null}
        info=JSONObject().put("loading",true)
        job=scope.launch{
            val result=withContext(Dispatchers.IO){
                runCatching{
                    var obj=if(uri!=null)selected(ctx,uri,pick)
                        else JSONObject(shared?.toString()?:"{}")
                    if(!save && uri!=null && pick !in listOf("auto","off") && !obj.has("content"))obj=selected(ctx,uri,"auto").put("fallback",true)
                    val data=obj.remove("content") as? String
                    obj.put("pick",if(obj.optBoolean("fallback"))"auto" else pick)
                    val decoded=if(data.isNullOrEmpty())null else runCatching{CaptionTrack(obj.getString("name"),data)}.getOrElse{
                        obj.put("error","字幕格式无法解析，请选择其他文件")
                        null
                    }
                    val packet=if(publish!=null && decoded!=null)
                        packSharedTrack(JSONObject().put("rows",JSONArray()),JSONObject().put("name",obj.getString("name")).put("content",data))
                        else null
                    Triple(obj,decoded,packet)
                }.onFailure{Log.w("BanSub","caption load failed "+it.javaClass.simpleName)}.getOrNull()
            }
            if(result==null){
                info=JSONObject().put("error","字幕读取失败，请重试或更换文件")
            }else{
                track?.close();info=result.first;track=result.second
                result.third?.let{publish?.invoke(it)}
                if(save&&!info.has("error")&&key.isNotEmpty())prefs.edit().putString(key,pick).apply()
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CaptionTrack(name:String,encoded:String){
    private val source:Subtitle?
    private var styled:StyledAss?=null
    @Synchronized fun close(){styled?.close();styled=null}
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply{
        textAlign=Paint.Align.CENTER;strokeJoin=Paint.Join.ROUND;isFakeBoldText=true
    }
    private var last=-1
    private var lines=emptyList<String>()
    init{
        require(encoded.length<=MAX*2)
        val raw=Base64.decode(encoded,Base64.DEFAULT)
        require(raw.size in 1..MAX)
        val text=decodeText(raw,name)
        require(text.lineSequence().take(40001).count()<=40000)
        val bytes=text.toByteArray()
        val parser:androidx.media3.extractor.text.SubtitleParser=when(name.substringAfterLast('.').lowercase()){
            "ass","ssa"->SsaParser()
            "vtt"->WebvttParser()
            "srt"->SubripParser()
            else->error("unknown format")
        }
        // Avoid parsing thousands of ASS effects twice.
        if(parser is SsaParser)styled=runCatching{StyledAss(bytes)}.onFailure{Log.w("BanSub","ASS fallback",it)}.getOrNull()
        source=if(styled!=null)null else parser.parseToLegacySubtitle(bytes,0,bytes.size).also{require(it.eventTimeCount>0)}
        Log.i("BanSub","loaded bytes="+bytes.size+" styled="+(styled!=null))
    }
    fun event(ms:Int)=styled?.event(ms)?:source?.getNextEventTimeIndex(ms*1000L)?:-1
    @Synchronized fun maskTop(canvas:Canvas,ms:Int){styled?.maskTop(canvas,ms)}
    @Synchronized fun occupiesTop(ms:Int)=styled?.prepare(ms)==true
    @Synchronized fun draw(canvas:Canvas,ms:Int,below:Boolean=false){
        styled?.let{it.draw(canvas,ms,below);return}
        val source=source?:return
        var firstBaseline=0f
        val index=event(ms)
        if(index!=last||last==-1){
            lines=source.getCues(ms*1000L).flatMap{it.text?.toString().orEmpty().lines()}
                .map{it.trim()}.filter{it.isNotEmpty()&&it.length<=220}.distinct().take(4)
            last=index
        }
        lines.forEachIndexed{i,line->
            paint.textSize=if(i==0)54f else 43f
            paint.textSize*=minOf(1f,1760f/paint.measureText(line).coerceAtLeast(1f))
            if(below && i==0)firstBaseline=1092f-paint.ascent()
            val y=if(below)firstBaseline+i*55 else 1016f-(lines.size-i-1)*55
            paint.style=Paint.Style.STROKE;paint.strokeWidth=7f;paint.color=0xec090911.toInt()
            canvas.drawText(line,960f,y,paint)
            paint.style=Paint.Style.FILL;paint.color=Color.WHITE
            canvas.drawText(line,960f,y,paint)
        }
    }
}