package dev.cxr.byp.banying

import android.app.Activity
import android.speech.*
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import android.widget.Toast
import org.json.*
import java.io.ByteArrayInputStream
import dev.cxr.duo.Lobby
import dev.cxr.duo.SharedShelf

class Home:Activity(){
    companion object {
        private var current=java.lang.ref.WeakReference<Home>(null)
        fun dismissLibrary(){current.get()?.finish()}
    }
    private var prompt:android.app.AlertDialog?=null
    fun offerRoom(){
        library.web.evaluateJavascript("window.inRoom="+(dev.cxr.duo.Room.active?.connected==true),null)
        val room=dev.cxr.duo.Room.active?.takeIf{it.connected&&!it.closed}?:return
        if(prompt?.isShowing==true||isFinishing)return
        prompt=android.app.AlertDialog.Builder(this)
            .setTitle("双人放映室仍在连接")
            .setMessage("影片已暂停，麦克风已关闭。可以直接回到放映室。")
            .setCancelable(false)
            .setPositiveButton("返回放映室"){_,_->
                if(room.connected&&!room.closed){
                    startActivity(Intent(this,dev.cxr.duo.platform.LaunchActivity::class.java))
                    finish()
                }else Toast.makeText(this,"房间已断开",Toast.LENGTH_SHORT).show()
            }.setNeutralButton("留在首页"){_,_->Toast.makeText(this,"点一起看即可返回房间",Toast.LENGTH_SHORT).show()}
            .setNegativeButton("离开放映室"){_,_->room.close();library.web.evaluateJavascript("window.inRoom=false",null)}.show()
    }
    private lateinit var library:LibraryWindow
    private var recognizer:android.speech.SpeechRecognizer?=null
    private val timer=android.os.Handler(android.os.Looper.getMainLooper())
    private var request=""
    fun stopSpeech(){
        request=""
        timer.removeCallbacksAndMessages(null)
        val r=recognizer
        recognizer=null
        runCatching{r?.cancel()}
        runCatching{r?.destroy()}
    }
    private fun result(id:String,value:String){
        if(id!=request)return
        stopSpeech()
        library.web.evaluateJavascript("window.roomSpeech?.("+JSONObject.quote(id)+","+JSONObject.quote(value)+")",null)
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,names,results)
        if(code==83 && request.isNotEmpty()){
            if(results.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED)speak(request)
            else result(request,"")
        }
    }
    override fun onStop(){if(recognizer!=null)result(request,"");super.onStop()}
    fun speak(id:String){
        stopSpeech()
        request=id
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),83)
            return
        }
        runCatching{
            check(SpeechRecognizer.isRecognitionAvailable(this))
            val r=SpeechRecognizer.createSpeechRecognizer(this)
            recognizer=r
            r.setRecognitionListener(object:RecognitionListener{
                override fun onReadyForSpeech(params:Bundle?){}
                override fun onBeginningOfSpeech(){}
                override fun onRmsChanged(rmsdB:Float){}
                override fun onBufferReceived(buffer:ByteArray?){}
                override fun onEndOfSpeech(){}
                override fun onEvent(eventType:Int,params:Bundle?){}
                override fun onPartialResults(partialResults:Bundle?){}
                override fun onError(error:Int){android.util.Log.w("BanSpeech","error="+error);result(id,"")}
                override fun onResults(results:Bundle?){
                    result(id,results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().take(64))
                }
            })
            timer.postDelayed({result(id,"")},13000)
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE,"zh-CN")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
            })
        }.onFailure{result(id,"")}
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        current=java.lang.ref.WeakReference(this)
        val ctx=applicationContext
        kotlin.concurrent.thread(name="BanExitInfo"){
            runCatching{
                ctx.getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(ctx.packageName,0,3).forEach{
                        android.util.Log.i("BanExit","time="+it.timestamp+" reason="+it.reason+" status="+it.status+" pssKB="+it.pss)
                    }
            }
        }
        library=LibraryWindow(this)
        setContentView(library.web)
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data)
        if(code==74 && result==RESULT_OK)data?.data?.let{uri->
            val ok=runCatching{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}.isSuccess
            Toast.makeText(this,if(ok)"已授权，请重新打开同目录视频" else "未取得文件夹权限",Toast.LENGTH_SHORT).show()
        }
        if(code==31 && result==RESULT_OK)library.file(data?.data)
    }
    override fun onResume(){super.onResume();library.resume();offerRoom()}
    override fun onPause(){library.pause();super.onPause()}
    override fun onBackPressed(){library.web.evaluateJavascript("window.back?.()"){if(it!="true")finish()}}
    override fun onDestroy(){prompt?.dismiss();stopSpeech();library.dispose();super.onDestroy()}
}

class LibraryWindow(private val host:Activity,private val room:dev.cxr.duo.Room?=null,
    private val cast:((Intent)->Unit)?=null,private val fold:(()->Unit)?=null):ContextWrapper(host){
    internal val mover=dev.cxr.arc.LibraryMover()
    val captions=Captions(host)
    val web=WebView(host)
    internal fun foldLibrary(){fold?.invoke()}
    fun openCaptions(){
        web.postDelayed({if(!disposed)web.evaluateJavascript("window.captionMenu?.()",null)},300)
    }
    private val link get()=Link.shared(host)
    private val pairing=Pairing(host){event,value->
        if(!disposed)web.evaluateJavascript("window.pairStatus?.("+JSONObject.quote(event)+","+JSONObject.quote(value)+")",null)
    }
    private val nonce=java.util.UUID.randomUUID().toString()
    private val picking=room!=null
    private val spatial=fold!=null
    @Volatile private var base=room?.film?.id?:0
    private var sending=false
    private var disposed=false
    private var fileBase=0
    private var playingKey=""
    fun nowPlaying(key:String?){
        playingKey=key.orEmpty()
        if(!disposed)web.evaluateJavascript("window.setPlaying?.("+JSONObject.quote(playingKey)+")",null)
    }
    fun changed(id:Int){
        if(disposed || id==base)return
        base=id;sending=false
        web.evaluateJavascript("window.projected?.($id)",null)
    }
    private fun share(uri:Uri,expected:Int,id:String,sec:Int,queue:List<SharedShelf.Episode>){
        val r=room?:return
        if(sending || (r.film?.id?:0)!=expected || r.closed)return
        if(!r.host && !r.guestEnabled){
            Toast.makeText(host,"对方暂不支持访客选片",Toast.LENGTH_SHORT).show();return
        }
        sending=true
        web.evaluateJavascript("sharing(true)",null)
        kotlin.concurrent.thread(name="RoomSelect"){
            runCatching{r.publish(uri,expected,id,sec,queue=queue)}.onFailure{
                android.util.Log.w("BanHome","cast failed "+it.javaClass.simpleName)
                host.runOnUiThread{
                    if(!disposed && base==expected){
                        sending=false
                        web.evaluateJavascript("sharing(false)",null)
                    }
                }
            }
        }
    }
    @Volatile private var catalog:Map<String,Long> = emptyMap()
    private var staging=""
    private class StagedSeries(val title:String,val downloaded:Long,val deprioritize:Boolean,val anilist:Int){
        val episodes=mutableListOf<SharedShelf.Episode>()
    }
    private val staged=linkedMapOf<Int,StagedSeries>()
    private val creditImage=Regex("""https://s[0-9]+\.anilist\.co/file/anilistcdn/(media/anime/cover|character)/(small|medium|large)/[A-Za-z0-9_-]+\.(jpg|jpeg|png|webp)""")
    private val validId=Regex("[a-f0-9-]{36}")
    private fun reply(data:ByteArray,mime:String="application/json")=WebResourceResponse(mime,"utf-8",ByteArrayInputStream(data))
    private fun json(obj:Any)=reply(obj.toString().toByteArray())
    private fun route(r:WebResourceRequest):WebResourceResponse{
        val u=r.url
        val path=u.path.orEmpty()
        fun arg(k:String)=u.getQueryParameter(k).orEmpty()
        fun bad()=WebResourceResponse("text/plain","utf-8",503,"Offline",emptyMap(),ByteArrayInputStream(byteArrayOf()))
        if(u.scheme!="https"||u.host!="banying.invalid"||r.isForMainFrame)return bad()
        try{
            if(path.matches(Regex("/img/[a-fA-F0-9]{32,40}"))){
                val cache=java.io.File(cacheDir,path.substringAfterLast('/'))
                fun image(bytes:ByteArray)=reply(bytes,if(bytes.firstOrNull()==137.toByte())"image/png" else "image/jpeg")
                if(cache.exists())return image(cache.readBytes())
                if(link.control==null)return bad()
                val bytes=link.request(path,false)
                if(bytes.isEmpty())return bad()
                if(bytes.size<2000000)cache.writeBytes(bytes)
                return image(bytes)
            }
            if(r.requestHeaders.entries.none{it.key.equals("X-Session",true)&&it.value==nonce})return bad()
            when(path){
                "/media-permission"->return json(JSONObject().put("granted",
                    checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO)==android.content.pm.PackageManager.PERMISSION_GRANTED))
                "/media"->{
                    val list=JSONArray()
                    val root=android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    val granted=checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO)==android.content.pm.PackageManager.PERMISSION_GRANTED
                    contentResolver.query(root,arrayOf("_id","_display_name","relative_path","_size"),"is_pending=0 AND is_trashed=0",null,"date_added DESC")?.use{ c->
                        while(c.moveToNext()){
                            val num=c.getLong(0)
                            if(num<=0 || c.getLong(3)<=0)continue
                            list.put(JSONObject().put("media",num).put("sec",dev.cxr.arc.localResume(this,ContentUris.withAppendedId(root,num))).put("name",c.getString(1)).put("folder",c.getString(2)).put("size",c.getLong(3)))
                        }
                    }
                    return json(JSONObject().put("files",list).put("granted",granted))
                }
                "/local"->{
                    val list=JSONArray()
                    val downloaded=synchronized(link){
                        link.scan()
                        link.files.map{(name,uri)->Triple(name,uri,link.ownedSizes[ContentUris.parseId(uri)])}
                    }
                    for((name,uri,bytes) in downloaded){
                        if(!name.matches(Regex(".*[.](mp4|mkv|m4v|webm|mov|avi|ts|wmv|flv|m2ts|mts|mpg|mpeg|3gp|ogv)",RegexOption.IGNORE_CASE)))continue
                        val key=Regex("-([a-f0-9]{8}) 原片[.][^.]+$").find(name)?.groupValues?.get(1)
                        val obj=JSONObject().put("name",name).put("num",ContentUris.parseId(uri))
                        if(key!=null)obj.put("history",Watch.latest(this,key))
                        if(bytes!=null && key!=null)obj.put("localSize",bytes).put("localName",name)
                        list.put(obj)
                    }
                    for(grant in documents()){
                        val name=runCatching{contentResolver.query(grant.uri,arrayOf("_display_name"),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}}.getOrNull()?:continue
                        if(!name.matches(Regex(".*[.](mp4|mkv|m4v|webm|mov|avi|ts|wmv|flv|m2ts|mts|mpg|mpeg|3gp|ogv)",RegexOption.IGNORE_CASE)))continue
                        val num=-1L-(grant.uri.toString().hashCode().toLong() and 0xffffffffL)
                        docs[num]=grant.uri
                        list.put(JSONObject().put("name",name).put("num",num).put("history",dev.cxr.arc.localHistory(this,grant.uri)))
                    }
                    return json(JSONObject().put("paired",link.key!=null).put("ready",link.control?.isClosed==false && link.stream?.isClosed==false).put("files",list))
                }
                "/cloud"->{
                    val id=arg("id")
                    require(r.method=="POST"&&catalog.containsKey(id))
                    val bytes=link.request("/cloud?id="+id,true)
                    if(bytes.isEmpty())return bad()
                    return reply(bytes)
                }
                "/state","/list","/sync","/add"->{
                    if(link.control==null)return bad()
                    val id=arg("id")
                    val url=if(path=="/add"){require(catalog.containsKey(id));"/add?mode=raw&id="+id}else if(path=="/state" && arg("since").toLongOrNull()!=null)"/state?since="+arg("since").toLong() else path
                    val bytes=link.request(url,path=="/add"||path=="/sync")
                    if(bytes.isEmpty())return bad()
                    if(path=="/list"){
                        // Only the id and size are needed to open a stream. Do not
                        // duplicate the entire WebView catalog in a second JSON tree.
                        val next=HashMap<String,Long>()
                        android.util.JsonReader(bytes.inputStream().reader(Charsets.UTF_8)).use{reader->
                            reader.beginArray()
                            while(reader.hasNext()){
                                var key=""
                                var length=0L
                                reader.beginObject()
                                while(reader.hasNext()){
                                    when(reader.nextName()){
                                        "id"->key=reader.nextString()
                                        "size"->if(reader.peek()==android.util.JsonToken.NUMBER)length=reader.nextLong() else reader.skipValue()
                                        else->reader.skipValue()
                                    }
                                }
                                reader.endObject()
                                if(key.matches(validId))next[key]=length
                            }
                            reader.endArray()
                        }
                        catalog=next
                        android.util.Log.i("BanHome","catalog ready, items="+next.size)
                    }
                    return reply(bytes)
                }
                "/remove-local"->{
                    require(r.method=="POST")
                    val num=arg("num").toLong()
                    val name=arg("file")
                    val key=checkNotNull(Regex("-([a-f0-9]{8}) 原片[.][^.]+$").find(name)).groupValues[1]
                    synchronized(link){
                        val uri=checkNotNull(link.files[name])
                        require(num>0 && ContentUris.parseId(uri)==num)
                        link.removeVideo(key,name)
                    }
                    return json(JSONObject().put("removed",num))
                }
                "/cast"->return json(CastLookup.query(host,arg("kind"),arg("value"),arg("page").toInt()))
                "/peer"->{
                    val peer=room?:return bad()
                    var token=""
                    when(arg("mode")){
                        "stop"->synchronized(staged){
                            staging="";staged.clear();peer.replaceShelf(emptyList())
                        }
                        "begin"->synchronized(staged){
                            staged.clear()
                            staging=java.util.UUID.randomUUID().toString()
                            token=staging
                        }
                        "append","finish"->synchronized(staged){
                            require(staging.isNotBlank() && staging==arg("key"))
                            if(arg("mode")=="finish"){
                                check(staged.isNotEmpty())
                                peer.replaceShelf(staged.values.map{SharedShelf.Series(it.title,it.episodes.toList(),it.downloaded,it.deprioritize,it.anilist)})
                                staged.clear();staging=""
                            }else{
                                val rows=JSONArray(arg("rows"))
                                require(rows.length() in 1..48)
                                for(i in 0 until rows.length()){
                                    val row=rows.getJSONArray(i)
                                    val id=row.getString(3)
                                    val num=row.optLong(4,0)
                                    if(!validId.matches(id))continue
                                    val size=catalog[id]?:0L
                                    val source=when{
                                        num>0 && link.files.values.any{ContentUris.parseId(it)==num}->"videos/$num"
                                        size>0 && link.stream?.isClosed==false->"stream/$id/$size"
                                        else->continue
                                    }
                                    val group=staged.getOrPut(row.getInt(0)){StagedSeries(row.getString(1).take(96),row.optLong(6,0L),row.optBoolean(7,false),row.optInt(8,0))}
                                    group.episodes.add(SharedShelf.Episode(row.getString(2).take(96),id,
                                        "content://dev.cxr.byp.banying.progress/$source",row.optString(5).takeIf{it.matches(Regex("[a-fA-F0-9]{32,40}"))}.orEmpty()))
                                }
                            }
                        }
                        "ask","play"->{
                            val play=arg("mode")=="play"
                            token=peer.queryShelf(JSONObject().put("group",arg("group").toInt())
                                .put("version",arg("version").take(36)).put("page",arg("page").toIntOrNull()?:0)
                                .put("newest",arg("newest")=="1").put("finishedLast",arg("finishedLast")=="1")
                                .put("poster",arg("poster")=="1").put("filter",arg("filter").take(50)).put("play",play)
                                .put("index",arg("index").toIntOrNull()?:-1).put("base",arg("base").toIntOrNull()?:-1))
                        }
                    }
                    return json(JSONObject().put("sharing",peer.shelf.current.series.size).put("response",peer.peerPage).put("token",token))
                }
                "/captions"->return json(captions.status())
                "/action"->{
                    val cmd=arg("cmd")
                    val id=arg("id")
                    val num=arg("num").toLongOrNull()
                    val media=arg("media").toLongOrNull()
                    val uri=if(cmd=="play" && media!=null){
                        require(media>0 && id.isEmpty() && num==null)
                        val source=ContentUris.withAppendedId(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,media)
                        checkNotNull(contentResolver.openFileDescriptor(source,"r")).close()
                        source
                    }else if(num!=null && num<0){checkNotNull(docs[num])}else if(num!=null){
                        require(link.files.values.any{ContentUris.parseId(it)==num})
                        Uri.parse("content://dev.cxr.byp.banying.progress/videos/"+num)
                    }else if(id.isNotEmpty()){
                        val len=checkNotNull(catalog[id])
                        require(len>0&&link.stream?.isClosed==false)
                        Uri.parse("content://dev.cxr.byp.banying.progress/stream/$id/$len")
                    }else null
                    val code=arg("code")
                    val expected=arg("generation").toIntOrNull()
                    val sec=arg("sec").toIntOrNull()?.coerceIn(0,86400)?:0
                    host.runOnUiThread{
                        if(!disposed&&!host.isFinishing&&!host.isDestroyed)runCatching{
                            when(cmd){
                                "forget"->if(num!=null && num<0 && uri!=null){
                                    contentResolver.releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    docs.remove(num)
                                    web.evaluateJavascript("wake()",null)
                                }
                                "speak"->if(host is Home && code.matches(Regex("[0-9]{1,16}")))host.speak(code)
                                "forgetJoined"->if(!spatial)host.getSharedPreferences("lastRoom",0).edit().clear().apply()
                                "resumeRoom"->if(host is Home)host.offerRoom()
                                "stopSpeech"->if(host is Home)host.stopSpeech()
                                "pair"->if(!spatial)pairing.begin()
                                "approve"->if(!spatial)pairing.confirm(code)
                                "endPair"->pairing.cancel()
                                "installer"->if(!spatial)pairing.export()
                                "subtitleFolder"->if(!spatial)host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),74)
                                "subtitle"->if(spatial&&(code=="below"||code=="off"||code=="show"||code=="auto"||code.matches(Regex("[a-f0-9-]{36}"))))captions.choose(code)
                                "permission"->host.requestPermissions(arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO),72)
                                "file"->if(spatial)web.evaluateJavascript("browseMedia()",null) else {fileBase=base;host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"),31)}
                                "back"->fold?.invoke()
                                "leave"->if(picking)(host as? dev.cxr.duo.platform.LaunchActivity)?.leaveRoom()
                                "play"->if(uri!=null && (!picking || expected==base))show(uri,id,sec,arg("title"),arg("queue"))
                                "create","fixed","join","advanced"->if(!spatial)lobby(cmd,code)
                            }
                        }.onFailure{Toast.makeText(this,"无法打开，请重试",Toast.LENGTH_SHORT).show()}
                    }
                    return json(JSONObject())
                }
            }
        }catch(e:Exception){android.util.Log.w("BanHome","$path "+e.javaClass.simpleName)}
        return bad()
    }
    private fun documents()=contentResolver.persistedUriPermissions.filter{it.isReadPermission && !android.provider.DocumentsContract.isTreeUri(it.uri)}.sortedByDescending{it.persistedTime}.take(40)
    private val docs=java.util.concurrent.ConcurrentHashMap<Long,Uri>()
    private fun lobby(mode:String,code:String){
        host.startActivityForResult(Intent(this,Lobby::class.java).putExtra("mode",mode).putExtra("digits",code),33)
    }
    private fun show(uri:Uri,id:String="",sec:Int=0,title:String="",queue:String=""){
        val upcoming=mutableListOf<SharedShelf.Episode>()
        val v=Intent(this,dev.cxr.arc.platform.LaunchActivity::class.java).setDataAndType(uri,"video/*").putExtra("sec",sec)
        if(id.matches(Regex("[a-f0-9-]{36}"))){
            v.putExtra("id",id)
            v.clipData=ClipData.newRawUri("番映",uri)
            val meta=JSONArray().put(JSONArray().put(id).put(title).put(sec))
            val next=runCatching{JSONArray(queue)}.getOrNull()
            if(next!=null)for(i in 0 until minOf(next.length(),24)){
                val row=next.optJSONArray(i)?:continue
                val key=row.optString(0)
                if(!key.matches(Regex("[a-f0-9-]{36}")))continue
                val file=row.optLong(3,0)
                val source=if(file>0 && link.files.values.any{ContentUris.parseId(it)==file})Uri.parse("content://dev.cxr.byp.banying.progress/videos/$file")
                    else if(catalog[key]!=null && link.stream?.isClosed==false)Uri.parse("content://dev.cxr.byp.banying.progress/stream/$key/"+catalog[key])
                    else continue
                if(picking)upcoming.add(SharedShelf.Episode("",key,source.toString()))
                v.clipData!!.addItem(ClipData.Item(source))
                meta.put(JSONArray().put(key).put(row.optString(1).take(128)).put(row.optInt(2).coerceIn(0,86400)))
            }
            v.putExtra("episodes",meta.toString())
        }
        if(picking){share(uri,base,id,sec,upcoming);return}
        if(spatial){cast?.invoke(v);return}
        host.startActivity(v)
        host.finish()
    }
    fun file(uri:Uri?){
        if(uri?.scheme!="content" || fileBase!=base)return
        runCatching{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
        show(uri)
    }
    init{
        // PICO attachment panels do not composite the hardware WebView layer.
        if(spatial)web.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE,null)
        web.setBackgroundColor(0xff101015.toInt())
        web.settings.apply{javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false}
        web.webViewClient=object:WebViewClient(){
            override fun onPageFinished(view:WebView,url:String){
                if(spatial)nowPlaying(playingKey)
                if(host is Home)view.evaluateJavascript("window.inRoom="+(dev.cxr.duo.Room.active?.connected==true),null)
            }
            override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest)=true
            override fun shouldInterceptRequest(view:WebView,r:WebResourceRequest):WebResourceResponse?=when{
                r.isForMainFrame && r.url.scheme=="data" -> null
                !r.isForMainFrame && r.method=="GET" && creditImage.matches(r.url.toString()) -> null
                else -> route(r)
            }
        }
        web.webChromeClient=object:WebChromeClient(){
            override fun onConsoleMessage(m:ConsoleMessage):Boolean{
                if(m.messageLevel()==ConsoleMessage.MessageLevel.ERROR)android.util.Log.w("BanHome","web error at "+m.lineNumber()+" "+m.message().take(100))
                return true
            }
        }
        val html=assets.open("home.html").bufferedReader().use{it.readText()}.replace("__SESSION__",nonce).replace("__PICK__",picking.toString())
            .replace("__FILM__",base.toString()).replace("__HOST__",(room?.host==true).toString()).replace("__SIDE__",spatial.toString())
        web.loadDataWithBaseURL("https://banying.invalid/",html,"text/html","utf-8",null)
    }
    fun resume(){web.onResume();web.evaluateJavascript("window.wake?.()",null)}
    fun pause(){web.evaluateJavascript("window.sleepPage?.()",null);web.onPause()}
    fun dispose(){disposed=true;captions.dispose();pairing.cancel();web.destroy()}
}
