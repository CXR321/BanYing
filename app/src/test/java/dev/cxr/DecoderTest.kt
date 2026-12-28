package dev.cxr

import dev.cxr.arc.Decoder
import dev.cxr.arc.decoder
import org.junit.Assert.assertEquals
import org.junit.Test

class DecoderTest {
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
