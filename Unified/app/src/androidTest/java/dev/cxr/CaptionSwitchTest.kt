package dev.cxr

import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.PixelCopy
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.arc.platform.LaunchActivity
import dev.cxr.byp.banying.Captions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Test

class CaptionSwitchTest {
    @Test fun externalAndEmbedded(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val cr=ctx.contentResolver
        val assets=inst.context.assets
        org.junit.Assume.assumeTrue("dualCheck.mkv" in assets.list("").orEmpty())
        val stem="CaptionCheck-"+java.util.UUID.randomUUID().toString().take(8)+" 原片"
        val created=mutableListOf<Uri>()
        fun insert(ext:String,mime:String):Uri {
            val values=ContentValues().apply{
                put("_display_name","$stem.$ext")
                put("relative_path","Download/番映/")
                put("mime_type",mime)
                put("is_pending",1)
            }
            val u=checkNotNull(cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
            created.add(u)
            assets.open("dualCheck.$ext").use{src->cr.openOutputStream(u)!!.use{src.copyTo(it)}}
            cr.update(u,ContentValues().apply{put("is_pending",0)},null,null)
            return u
        }
        var host:LaunchActivity?=null
        val c=Captions(ctx)
        fun verify(outer:Boolean):String{
            for(i in 1..200){if(!c.status().optBoolean("loading"))break;Thread.sleep(100)}
            val o=c.status()
            android.util.Log.i("SubCheck",o.toString().take(480))
            val files=o.getJSONArray("files")
            check(files.length()==2)
            check(o.getString("name").startsWith("内挂")!=outer)
            val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(b)
            val pixels=IntArray(b.width*b.height)
            val t=checkNotNull(c.track)
            val visible=(if(outer)listOf(115000,117000,119000) else (114000..129000 step 500)).any{ms->
                t.draw(canvas,ms)
                b.getPixels(pixels,0,b.width,0,0,b.width,b.height)
                pixels.count{it ushr 24>64}>100
            }
            b.recycle()
            check(visible){"No subtitle pixels"}
            return (0 until files.length()).map{files.getJSONObject(it)}.first{it.getString("name").startsWith("内挂")}.getString("id")
        }
        try{
            val u=insert("mkv","video/x-matroska")
            insert("ass","application/octet-stream")
            val h=inst.startActivitySync(Intent(ctx,LaunchActivity::class.java).setData(u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LaunchActivity
            host=h
            // Kotlin mangles this internal accessor differently in signed release and preview.
            val output=h.javaClass.methods.single{it.name.startsWith("getVideoOutput")&&it.parameterCount==0}
            val frames=mutableSetOf<Int>()
            for(i in 1..40){
                Thread.sleep(300)
                val surf=output.invoke(h) as? android.view.Surface?:continue
                if(!surf.isValid)continue
                val b=Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888)
                val done=CompletableFuture<Int>()
                PixelCopy.request(surf,b,{done.complete(it)},Handler(Looper.getMainLooper()))
                if(done.get(2,TimeUnit.SECONDS)==PixelCopy.SUCCESS){
                    val pixels=IntArray(160*90)
                    b.getPixels(pixels,0,160,0,0,160,90)
                    if(pixels.toSet().size>16)frames.add(pixels.contentHashCode())
                }
                b.recycle()
                if(frames.size>=4)break
            }
            android.util.Log.i("SubCheck","Video frames="+frames.size)
            check(frames.size>=4)
            inst.runOnMainSync{c.bind(u)}
            val inner=verify(true)
            inst.runOnMainSync{c.choose(inner,false)}
            verify(false)
            inst.runOnMainSync{c.choose("auto",false)}
            verify(true)
        }finally{
            inst.runOnMainSync{c.dispose();host?.finish()}
            Thread.sleep(800)
            for(u in created){
                ctx.getSharedPreferences("localProgress",0).edit().remove(dev.cxr.arc.localKey(u)).apply()
                cr.delete(u,null,null)
            }
        }
    }
}
