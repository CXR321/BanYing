package dev.cxr.byp.banying

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

// Only the supplier resolves the original cover. Keep individual control packets small.
internal fun shelfPoster(ctx:Context,hash:String):String{
    require(hash.matches(Regex("[a-fA-F0-9]{32,40}")))
    val cached=File(ctx.cacheDir,hash)
    val bytes=if(cached.isFile)cached.readBytes() else Link.shared(ctx).request("/img/$hash",false)
    require(bytes.size in 1..2000000)
    val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
    require(opt.outWidth in 1..8192 && opt.outHeight in 1..8192)
    opt.inJustDecodeBounds=false
    opt.inSampleSize=(maxOf(opt.outWidth,opt.outHeight)/240).coerceAtLeast(1)
    val src=BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)?:return ""
    try{
        for(size in listOf(200,144,100)){
            val scale=minOf(1f,size.toFloat()/maxOf(src.width,src.height))
            val img=Bitmap.createScaledBitmap(src,(src.width*scale).toInt().coerceAtLeast(1),(src.height*scale).toInt().coerceAtLeast(1),true)
            val buf=ByteArrayOutputStream()
            img.compress(Bitmap.CompressFormat.JPEG,72,buf)
            if(img!==src)img.recycle()
            if(buf.size() in 1..6600)return Base64.encodeToString(buf.toByteArray(),Base64.NO_WRAP)
        }
        return ""
    }finally{src.recycle()}
}
