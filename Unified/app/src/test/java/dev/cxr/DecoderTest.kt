package dev.cxr

import dev.cxr.arc.Decoder
import dev.cxr.arc.decoder
import org.junit.Assert.assertEquals
import org.junit.Test

class DecoderTest {
    @Test fun sourceDimensionsAreNotForcedToFullHd(){
        for((w,h) in listOf(1280 to 720,1920 to 804,2560 to 1440,3840 to 1608,3840 to 2160)){
            val header=byteArrayOf(0x1a,0x45,-33,-93,-128,0x18,0x53,-128,0x67,-1,
                0x16,0x54,-82,0x6b,-116,-82,-118,-32,-120,
                -80,-126,(w shr 8).toByte(),w.toByte(),-70,-126,(h shr 8).toByte(),h.toByte())
            val probe=dev.cxr.arc.videoProbe(header,header.size)
            assertEquals(w,probe.width)
            assertEquals(h,probe.height)
            for(n in header.indices)assertEquals(0,dev.cxr.arc.videoProbe(header,n).width)
        }
    }
    @Test fun surroundAudioUsesVlcWithoutForcingSoftwareVideo(){
        val mkv=byteArrayOf(0x1a,0x45,0xdf.toByte(),0xa3.toByte())+ByteArray(16)
        for(codec in listOf("A_EAC3","A_AC3","A_DTS","A_TRUEHD")){
            val header=mkv+codec.toByteArray()
            assertEquals(Decoder.VLC,decoder(header,header.size))
            assertEquals(Decoder.SYSTEM,decoder(header,mkv.size))
        }
        val aac=mkv+"A_AAC".toByteArray()
        assertEquals(Decoder.SYSTEM,decoder(aac,aac.size))
        assertEquals(Decoder.SYSTEM,decoder(aac,-1))
    }
}
