package dev.cxr

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.duo.*
import org.json.JSONObject
import org.junit.Test

class ShelfLoopTest {
    @Test fun bothDirections(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val host=Room(ctx,true).listen()
        val guest=Room(ctx)
        val file=java.io.File.createTempFile("shelf",".bin",ctx.cacheDir)
        fun request(r:Room,q:JSONObject):JSONObject{
            val id=r.queryShelf(q)
            repeat(150){
                Thread.sleep(40)
                if(r.peerPage.isNotEmpty()){
                    val result=JSONObject(r.peerPage)
                    if(result.getString("token")==id)return result
                }
            }
            error("timeout")
        }
        try{
            guest.join(host.invite)
            Thread.sleep(800)
            val bytes=ByteArray(65536){(it%251).toByte()}
            file.writeBytes(bytes)
            for((turn,owner) in listOf(host,guest).withIndex()){
                val base=turn*2;val viewer=if(owner===host)guest else host
                val ep=SharedShelf.Episode("第十二集","secret",Uri.fromFile(file).toString())
                owner.replaceShelf(listOf(SharedShelf.Series("测试",listOf(ep,ep.copy(label="第十三集")))))
                val page=JSONObject().put("group",-1).put("page",0)
                val listing=request(viewer,page)
                check(listing.getInt("total")==1)
                page.put("group",0).put("version",listing.getString("version"))
                val sub=request(viewer,page)
                check(sub.toString().contains("第十二集") && !sub.toString().contains("secret"))
                page.put("play",true).put("index",0).put("base",base)
                check(request(viewer,page).getBoolean("accepted"))
                Thread.sleep(400)
                val f=checkNotNull(viewer.film)
                check(f.id==base+1 && f.uri==null)
                val buf=ByteArray(4096)
                viewer.fetch(f,0L,buf,buf.size)
                check(buf.contentEquals(bytes.copyOf(buf.size)))
                check(f.hasNext && owner.film?.hasNext==true)
                viewer.advance(f.id)
                for(j in 1..60){if(viewer.film?.id==base+2)break;Thread.sleep(100)}
                val last=checkNotNull(viewer.film)
                check(last.id==base+2 && !last.hasNext && last.uri==null)
                viewer.fetch(last,0L,buf,buf.size)
                check(buf.contentEquals(bytes.copyOf(buf.size)))
                owner.replaceShelf(emptyList())
                check(request(viewer,page.put("base",base+2)).has("error"))
            }
        }finally{guest.close();host.close();file.delete()}
    }
}
