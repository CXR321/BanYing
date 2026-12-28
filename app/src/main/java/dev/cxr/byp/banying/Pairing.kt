package dev.cxr.byp.banying

import android.app.Activity
import android.content.ContentValues
import android.provider.MediaStore
import android.widget.Toast
import android.util.AtomicFile
import dev.cxr.duo.Identity
import java.io.File
import java.net.*
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.*
import kotlin.concurrent.thread

class Pairing(private val host:Activity,private val message:(String,String)->Unit){
    @Volatile private var listener:SSLServerSocket?=null
    @Volatile private var active:SSLSocket?=null
    @Volatile private var pending:CountDownLatch?=null
    @Volatile private var epoch=0
    private val random=SecureRandom()
    fun cancel(){
        epoch++
        pending=null
        runCatching{listener?.close()}
        runCatching{active?.close()}
    }
    fun confirm(code:String){
        if(code==shown && code.isNotEmpty())pending?.countDown()
    }
    @Volatile private var shown=""
    private fun emit(id:Int,event:String,value:String=""){
        host.runOnUiThread{if(id==epoch&&!host.isDestroyed)message(event,value)}
    }
    fun begin(){
        cancel()
        val id=epoch
        thread(name="ShelfPair"){
            try{
                val identity=Identity()
                val server=identity.tls.serverSocketFactory.createServerSocket(38753) as SSLServerSocket
                server.use{
                    if(id!=epoch)return@thread
                    listener=server
                    server.soTimeout=180000
                    val ips=NetworkInterface.getNetworkInterfaces().toList().filter{it.isUp}.flatMap{it.inetAddresses.toList()}.filterIsInstance<Inet4Address>().filterNot{it.isLoopbackAddress || it.isAnyLocalAddress || it.isMulticastAddress}.sortedByDescending{it.isSiteLocalAddress}.map{it.hostAddress}
                    emit(id,"ready",ips.joinToString(" / "))
                    val socket=server.accept() as SSLSocket
                    active=socket
                    socket.use{
                        if(id!=epoch)return@thread
                        socket.soTimeout=8000
                        socket.startHandshake()
                        val input=socket.inputStream
                        val output=socket.outputStream
                        fun send(s:String){output.write((s+"\n").toByteArray());output.flush()}
                        val request=Link.line(input)
                        require(request.matches(Regex("BY1 [0-9a-f]{64}")))
                        val nonce=Link.hex(ByteArray(32).also{random.nextBytes(it)})
                        val fingerprint=Link.hex(socket.session.localCertificates[0].encoded)
                        shown=Link.hex((fingerprint+request+nonce).toByteArray()).take(8).uppercase()
                        val approval=CountDownLatch(1)
                        pending=approval
                        send(nonce)
                        socket.soTimeout=90000
                        require(Link.line(input)=="confirm")
                        emit(id,"verify",shown)
                        check(approval.await(90,TimeUnit.SECONDS)&&epoch==id)
                        val key=Link.hex(ByteArray(32).also{random.nextBytes(it)})
                        send(key)
                        socket.soTimeout=90000
                        check(Link.line(input)=="saved"&&epoch==id)
                        val file=AtomicFile(File(host.filesDir,"desktop.key"))
                        val out=file.startWrite()
                        try{out.write(key.toByteArray());file.finishWrite(out)}catch(e:Exception){file.failWrite(out);throw e}
                        Link.instance?.close()
                        Link.shared(host)
                        send("ok")
                        emit(id,"done")
                    }
                }
            }catch(e:Exception){emit(id,"error")}
        }
    }
    fun export(){
        thread{
            val cr=host.contentResolver
            val name="BanYing-Setup-x64.exe"
            val success=runCatching{
                val uri=checkNotNull(cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
                    put("_display_name",name);put("relative_path","Download/");put("mime_type","application/octet-stream");put("is_pending",1)
                }))
                try{
                    host.assets.open(name).use{source->checkNotNull(cr.openOutputStream(uri)).use{source.copyTo(it)}}
                    cr.update(uri,ContentValues().apply{put("is_pending",0)},null,null)
                }catch(e:Exception){cr.delete(uri,null,null);throw e}
            }.isSuccess
            host.runOnUiThread{Toast.makeText(host,if(success)"已保存到头显 Download，请复制到 Windows 电脑打开" else "保存失败，请检查剩余空间",Toast.LENGTH_LONG).show()}
        }
    }
}
