package dev.cxr.duo

import dev.cxr.byp.banying.score
import org.junit.Assert.*
import org.junit.Test

class MovieCaptionTest {
    @Test fun matchMovieByTitleAndYear(){
        val stem="THE FURTHER MIS-ADVENTURES OF CLIFF BOOTH (2026)"
        val video=stem+" - 2160p WEB-DL DoVi HDR10 H265 DDP 5.1 Atmos"
        val sub=stem+" - 1080p WEB-DL HDR DV H264 DDP 5.1 Atmos.default.chi.zh-cn.srt"
        assertTrue(score(video,sub)>score(video,sub.replace("zh-cn","en")))
        assertEquals(0,score(video,sub.replace("2026","1999")))
        assertEquals(0,score(video,sub.replace("CLIFF","OTHER")))
        assertTrue(score(video,"$video.srt")>score(video,sub))
    }
}
