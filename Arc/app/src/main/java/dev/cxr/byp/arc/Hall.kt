package dev.cxr.byp.arc

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import kotlinx.coroutines.*

class Hall {
    val room=Entity()
    private val glows=mutableListOf<Pair<UnlitMaterial,Float>>()
    private val tint=FloatArray(3)
    private suspend fun layer(name:String, strength:Float) {
        val additive=strength>0f
        val mat=UnlitMaterial.create(if(additive) BlendingMode.ADD else BlendingMode.OPAQUE)
        val texture=TextureResource.load("$name.png",option=TextureCreateOption().apply {
            textureEncoding=TextureEncoding.SRGB
        })
        mat.setBaseColorTexture(texture)
        mat.setBaseColor(if(additive) Color4.BLACK else Color4(1f,1f,1f,1f))
        val part=Entity()
        part.components[TransformComponent::class.java]=TransformComponent()
        part.components[ModelComponent::class.java]=ModelComponent(MeshResource.load("$name.obj"),mat)
        room.addChild(part)
        if(additive) glows.add(mat to strength)
    }
    suspend fun create(parent:Entity) {
        room.components[TransformComponent::class.java]=TransformComponent()
        layer("night",0f)
        parent.addChild(room)
        try {
            layer("ripple",.049f)
            layer("haze",.004f)
        } catch(e:CancellationException){throw e}
        catch(e:Exception){Log.w("BanYingCinema","Light layer unavailable",e)}
        Log.i("BanYingCinema","Lake ready, light layers=${glows.size}")
    }
    fun light(rgb:FloatArray, factor:Float){
        val average=(rgb[0]+rgb[1]+rgb[2])/3f
        for(i in 0..2){
            val value=(.82f*rgb[i]+.18f*average).coerceIn(0f,.84f)
            tint[i]+=(value*value-tint[i])*factor
        }
        for((m,k) in glows)m.setBaseColor(Color4(k*tint[0],k*tint[1],k*tint[2],1f))
    }
    // Decode only tiny nearby sync frames off the playback thread. Keep the main decoder independent.
    suspend fun follow(host:Context,uri:Uri,position:()->Int) {
        if(glows.isEmpty())return
        val reader=MediaMetadataRetriever()
        try {
            withContext(Dispatchers.IO){reader.setDataSource(host,uri)}
            while(currentCoroutineContext().isActive) {
                val time=position().toLong()*1000
                val sample=withContext(Dispatchers.IO) {
                    val thumb=reader.getScaledFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,32,18)
                    val rgb=FloatArray(3)
                    if(thumb!=null)try{
                        val pixels=IntArray(thumb.width*thumb.height)
                        thumb.getPixels(pixels,0,thumb.width,0,0,thumb.width,thumb.height)
                        // Leave out the usual top comments and bottom subtitle bands.
                        val first=thumb.height/6*thumb.width
                        for(j in first until pixels.size-first)for(i in 0..2)
                            rgb[i]+=((pixels[j] shr (16-i*8)) and 255)/(255f*(pixels.size-2*first))
                    }finally{thumb.recycle()}
                    rgb
                }
                repeat(14){light(sample,.16f);delay(60)}
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){Log.w("BanYingCinema","Using fixed lights",e);light(FloatArray(3),1f)}
        finally {withContext(NonCancellable+Dispatchers.IO){reader.release()}}
    }
}
