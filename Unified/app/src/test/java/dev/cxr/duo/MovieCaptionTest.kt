package dev.cxr.duo

import dev.cxr.byp.banying.*
import org.junit.Assert.*
import org.junit.Test

class MovieCaptionTest {
    @Test fun bilingualFirst(){
        assertTrue(score("S01E01","S01E01.CHS_JPN.ass")>score("S01E01","S01E01.chs.srt"))
        assertTrue(languageRank("中日双语")>languageRank("zh-Hans"))
        assertTrue(languageRank("zho")>languageRank("English"))
        assertEquals(4,sampleRank("这是一行字幕\n".repeat(8)))
        assertEquals(1,sampleRank("これは日本語です\n".repeat(8)))
    }
    @Test fun matchingRomanizationVariant(){
        val v="[VCB-Studio] Shoujo Conte All Starlight [01][Ma10p_1080p][x265_flac]"
        val s="[Nekomoe kissaten] Shoujo Conto All Starlight 01 [BDRip 1080p HEVC-10bit FLAC].SC.ass"
        assertTrue(score(v,s)>score(v,s.replace(".SC.",".TC.")))
        assertEquals(0,score(v,s.replace(" 01 "," 02 ")))
    }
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
