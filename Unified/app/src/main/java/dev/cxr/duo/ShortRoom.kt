package dev.cxr.duo

import android.util.Base64
import org.json.JSONObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.*
import javax.crypto.spec.*

import kotlin.concurrent.thread

class ShortRoom(private val code:String){
    class Occupied:Exception()
    class Failure(val hint:String):Exception(hint)
    companion object {
        private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(4,TimeUnit.SECONDS).callTimeout(12,TimeUnit.SECONDS)
            .dns(object:Dns{
                override fun lookup(hostname:String):List<InetAddress>{
                    if(hostname!="tongying-duo.pages.dev")return Dns.SYSTEM.lookup(hostname)
                    // Newly created Pages domains can be missing from a hotspot's DNS cache.
                    // Keep the original TLS hostname and normal certificate verification.
                    val normal=runCatching{Dns.SYSTEM.lookup(hostname)}.getOrDefault(emptyList())
                    return (normal+listOf("172.66.45.34","172.66.46.222").map{InetAddress.getByName(it)}).distinct()
                }
            }).build()
        private val rng=SecureRandom()
        fun generate()=rng.nextInt(10000).toString().padStart(4,'0')
        private const val flags=Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    }
    private fun ByteArray.hex()=joinToString(""){"%02x".format(it)}
    private val secret=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(code.toCharArray(),"TongYing/v1/$code".toByteArray(),100000,256)).encoded
    private val id=MessageDigest.getInstance("SHA-256").digest(secret).hex()
    private val owner=ByteArray(32).also(rng::nextBytes).hex()
    private fun crypt(kind:String,value:String,encrypt:Boolean):String{
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        val bytes=if(encrypt)value.toByteArray() else Base64.decode(value,flags)
        val nonce=if(encrypt)ByteArray(12).also(rng::nextBytes) else bytes.copyOfRange(0,12)
        cipher.init(if(encrypt)Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,SecretKeySpec(secret,"AES"),GCMParameterSpec(128,nonce))
        cipher.updateAAD(kind.toByteArray())
        return if(encrypt)Base64.encodeToString(nonce+cipher.doFinal(bytes),flags)
            else String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8)
    }
    private fun call(op:String,data:String?=null,hostKey:String=owner):String? {
        val payload=JSONObject().put("op",op).put("id",id).put("data",data)
        if(op in listOf("create","poll","cancel"))payload.put("key",hostKey)
        val bytes=payload.toString().toByteArray()
        val req=Request.Builder().url("https://tongying-duo.pages.dev/v1")
            .post(bytes.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { response ->
            if(op=="create"&&response.code==409)throw Occupied()
            return when(response.code){
                200,201->response.peekBody(45001).string().also{require(it.length<=45000)}
                202->null
                404,409->throw Failure(if(op=="create")"号码已占用，请重新建房" else "房间不存在、已过期或已有人加入")
                429->throw Failure("操作过于频繁，请稍后再试")
                else->throw Failure("房间服务暂不可用，可改用其他连接方式")
            }
        }
    }
    var checkDigits=""
        private set
    private fun verifyPair(offer:String,answer:String){
        val digest=MessageDigest.getInstance("SHA-256").digest((offer+"|"+answer).toByteArray())
        checkDigits=((java.nio.ByteBuffer.wrap(digest).int and Int.MAX_VALUE)%10000).toString().padStart(4,'0')
    }
    fun host(room:Room,fixed:Boolean=false,show:(String)->Unit):String{
        val offer=room.prepareRtc()
        check(!room.closed)
        try{
            if(fixed){
                // Only revoke our own previous unanswered invite, e.g. after process death.
                val prefs=room.context.getSharedPreferences("pendingInvites",0)
                prefs.getString(id,null)?.let { call("cancel",hostKey=it) }
                prefs.edit().putString(id,owner).commit()
            }
            call("create",crypt("offer",offer,true))
            show(code)
            val deadline=android.os.SystemClock.elapsedRealtime()+3_600_000L
            while(!room.closed){
                if(android.os.SystemClock.elapsedRealtime()>=deadline)throw Failure("邀请已过期，请重新建房")
                Thread.sleep(1800)
                if(room.closed)break
                val answer=try{call("poll")}catch(_:java.io.IOException){Thread.sleep(2000);continue}?:continue
                return crypt("answer",answer,false).also{verifyPair(offer,it)}
            }
            error("cancelled")
        }finally{thread{runCatching{call("cancel")}}}
    }
    fun join(room:Room){
        val offer=crypt("offer",checkNotNull(call("offer")),false)
        check(!room.closed)
        val answer=room.prepareRtc(offer)
        check(!room.closed)
        verifyPair(offer,answer)
        call("answer",crypt("answer",answer,true))
    }
}
