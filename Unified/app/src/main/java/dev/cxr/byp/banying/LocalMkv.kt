package dev.cxr.byp.banying

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.media3.common.*
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import androidx.media3.extractor.mkv.MatroskaExtractor
import org.json.*
import java.util.Locale
import java.util.UUID

// Only scan local MKVs. Network sources use the PC extractor so the headset
// never has to download the entire video just to read its subtitles.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object LocalMkv {
    private const val LIMIT=MAX_SUB_BYTES
    private class TextTrack(val number:Int):TrackOutput by DiscardingTrackOutput(){
        var format:Format?=null
        var cue=""
        var count=0
        var overflow=false
        val text=StringBuilder()
        override fun format(format:Format){
            if(format.sampleMimeType==MimeTypes.APPLICATION_SUBRIP)this.format=format
            if(format.sampleMimeType==MimeTypes.TEXT_SSA && format.initializationData.size>=2){
                this.format=format
                if(text.isEmpty())text.append(String(format.initializationData[1],Charsets.UTF_8).trimEnd()).append('\n')
            }
        }
        override fun sampleData(data:ParsableByteArray,length:Int,sampleDataPart:Int){
            if(format!=null && length in 1..LIMIT && text.length<LIMIT)cue=data.readString(length)
            else {if(format!=null && length>0)overflow=true;data.skipBytes(length)}
        }
        override fun sampleMetadata(timeUs:Long,flags:Int,size:Int,offset:Int,cryptoData:TrackOutput.CryptoData?){
            val sample=cue.trimEnd('\u0000','\n','\r')
            cue=""
            if(sample.isEmpty()||text.length>=LIMIT)return
            if(format?.sampleMimeType==MimeTypes.TEXT_SSA){
                // Media3 supplies relative end, read order, layer and the original styled payload.
                val fields=sample.substringAfter("Dialogue:","").trimStart().split(',',limit=5)
                if(fields.size!=5)return
                val parts=fields[1].split(':','.')
                if(parts.size!=4)return
                val (h,m,s,cs)=parts.map{it.toLongOrNull()?:return}
                val start=timeUs/10000
                fun stamp(t:Long)=String.format(Locale.US,"%d:%02d:%02d.%02d",t/360000,t/6000%60,t/100%60,t%100)
                val end=start+h*360000+m*6000+s*100+cs
                text.append("Dialogue: ").append(fields[3]).append(',').append(stamp(start)).append(',')
                    .append(stamp(end)).append(',').append(fields[4]).append('\n')
                count++
                return
            }
            val timing=sample.substringBefore(" --> ").substringAfterLast('\n')
            val end=sample.substringAfter(" --> ","").substringBefore('\n')
            val parts=end.split(':',',')
            if(parts.size!=4||timing!="00:00:00,000")return
            val duration=parts[0].toLong()*3600000+parts[1].toLong()*60000+parts[2].toLong()*1000+parts[3].toLong()
            fun stamp(t:Long)=String.format(Locale.US,"%02d:%02d:%02d,%03d",t/3600000,t/60000%60,t/1000%60,t%1000)
            val start=timeUs/1000
            text.append(++count).append('\n').append(stamp(start)).append(" --> ").append(stamp(start+duration))
                .append('\n').append(sample.substringAfter(" --> ").substringAfter('\n')).append("\n\n")
        }
    }
    private data class Track(val name:String,val id:String,val data:String,val rank:Int)
    private var cache:Pair<String,List<Track>>?=null
    @Synchronized private fun scan(ctx:Context,uri:Uri):List<Track>{
        val descriptor=ctx.contentResolver.openFileDescriptor(uri,"r")?:return emptyList()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use{stream->
            val stat=android.system.Os.fstat(stream.fd)
            val key=uri.toString()+":"+stat.st_size+":"+stat.st_mtime
            cache?.takeIf{it.first==key}?.let{return it.second}
            val tracks=mutableListOf<TextTrack>()
            var parsed=false
            val extractor=MatroskaExtractor(MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA or MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
            try{
                extractor.init(object:ExtractorOutput{
                    override fun track(id:Int,type:Int):TrackOutput=
                        if(type==C.TRACK_TYPE_TEXT && tracks.size<32)TextTrack(id).also{tracks.add(it)} else DiscardingTrackOutput()
                    override fun endTracks(){parsed=true}
                    override fun seekMap(seekMap:SeekMap){}
                })
                val input=stream.buffered(262144)
                val reader=DefaultExtractorInput({b,o,n->input.read(b,o,n)},0L,stat.st_size)
                val holder=PositionHolder()
                while(extractor.read(reader,holder)==Extractor.RESULT_CONTINUE){
                    if(parsed && tracks.none{it.format!=null})break
                    if(Thread.currentThread().isInterrupted)throw InterruptedException()
                }
                val result=tracks.sortedByDescending{(it.format?.selectionFlags?:0) and C.SELECTION_FLAG_DEFAULT}.mapNotNull{
                    val fmt=it.format?:return@mapNotNull null
                    if(it.count==0 || it.overflow)return@mapNotNull null
                    val bytes=it.text.toString().toByteArray()
                    if(bytes.size !in 1..LIMIT)return@mapNotNull null
                    val id=UUID.nameUUIDFromBytes((uri.toString()+"#mkv:"+it.number).toByteArray()).toString()
                    Track("内挂 · "+(fmt.label?:fmt.language?:"字幕")+" #"+it.number+(if(fmt.sampleMimeType==MimeTypes.TEXT_SSA)".ass" else ".srt"),id,Base64.encodeToString(bytes,Base64.NO_WRAP),languageRank("${fmt.label.orEmpty()} ${fmt.language.orEmpty()}"))
                }.sortedByDescending{it.rank}
                cache=key to result
                return result
            }finally{extractor.release()}
        }
    }
    fun add(ctx:Context,uri:Uri,pick:String,result:JSONObject,sideRank:Int=-1){
        val tracks=scan(ctx,uri)
        for(t in tracks)result.getJSONArray("files").put(JSONObject().put("name",t.name).put("id",t.id))
        if((tracks.firstOrNull()?.rank?:-1)>sideRank)result.put("auto",tracks.firstOrNull()?.id.orEmpty())
        val track=tracks.find{it.id==if(pick=="auto")result.optString("auto") else pick}?:return
        result.put("name",track.name).put("content",track.data)
    }
}
