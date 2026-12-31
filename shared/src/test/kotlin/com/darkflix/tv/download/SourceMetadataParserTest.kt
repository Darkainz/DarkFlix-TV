package com.darkflix.tv.download

import com.darkflix.tv.provider.SubtitleTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceMetadataParserTest {
    @Test
    fun `provider tags and aliases normalize without merging MULTI or VOSTFR into VF`() {
        assertEquals("VF", SourceMetadataParser.canonicalLanguageTag("vff"))
        assertEquals("VF", SourceMetadataParser.canonicalLanguageTag("VFQ"))
        assertEquals("VF", SourceMetadataParser.canonicalLanguageTag("fra"))
        assertEquals("VOSTFR", SourceMetadataParser.canonicalLanguageTag("STFR"))
        assertEquals("VO", SourceMetadataParser.canonicalLanguageTag("VOENG"))
        assertEquals("MULTI", SourceMetadataParser.canonicalLanguageTag("Multi"))
        assertNull(SourceMetadataParser.canonicalLanguageTag("?"))
        assertNull(SourceMetadataParser.canonicalLanguageTag("Auto"))
    }

    @Test
    fun `release tail ignores title words like The French Dispatch`() {
        assertNull(
            SourceMetadataParser.inferLanguage(label = "The.French.Dispatch.2021.1080p.BluRay.x264"),
        )
        assertEquals(
            "VF",
            SourceMetadataParser.inferLanguage(label = "The.French.Dispatch.2021.FRENCH.1080p.WEB-DL"),
        )
        assertEquals(
            "MULTI",
            SourceMetadataParser.inferLanguage(label = "Inception.2010.MULTi.VF2.AD.1080p"),
        )
    }

    @Test
    fun `url query and path segments provide language when provider omits it`() {
        assertEquals(
            "VOSTFR",
            SourceMetadataParser.inferLanguage(url = "https://cdn.example/watch/vostfr/movie?token=1"),
        )
        assertEquals(
            "VF",
            SourceMetadataParser.inferLanguage(url = "https://api.example/embed?id=42&lang=fr"),
        )
    }

    @Test
    fun `manifest audio tracks and French subtitles disambiguate VOSTFR VO VF and MULTI`() {
        val subs = listOf(SubtitleTrack("https://cdn.example/fr.vtt", "fr", "Français"))
        assertEquals(
            "VOSTFR",
            SourceMetadataParser.inferLanguage(
                subtitles = subs,
                manifestAudioLanguages = listOf("jpn"),
                manifestSubtitleLanguages = listOf("fre", "eng"),
            ),
        )
        assertEquals(
            "VF",
            SourceMetadataParser.inferLanguage(manifestAudioLanguages = listOf("fra")),
        )
        assertEquals(
            "MULTI",
            SourceMetadataParser.inferLanguage(manifestAudioLanguages = listOf("fra", "eng")),
        )
        assertEquals(
            "VO",
            SourceMetadataParser.inferLanguage(manifestAudioLanguages = listOf("eng")),
        )
    }

    @Test
    fun `multi audio manifest signal beats a misleading single language label`() {
        assertEquals(
            "MULTI",
            SourceMetadataParser.inferLanguage(
                providerLanguage = "VF",
                manifestAudioLanguages = listOf("fr", "en"),
            ),
        )
    }

    @Test
    fun `explicit French audio tag beats weaker manifest-only hints when not multi audio`() {
        assertEquals(
            "VF",
            SourceMetadataParser.inferLanguage(
                providerLanguage = "VF",
                label = "Release 1080p",
                manifestAudioLanguages = listOf("en"),
            ),
        )
    }

    @Test
    fun `unknown stays null instead of being guessed from French subtitles alone`() {
        val subs = listOf(SubtitleTrack("https://cdn.example/fr.srt", "fr", "Français"))
        assertNull(SourceMetadataParser.inferLanguage(subtitles = subs, label = "Lecteur Auto"))
    }

    @Test
    fun `strict quality parser rejects years codecs and audio bitrates and keeps HD unknown`() {
        assertNull(SourceMetadataParser.qualityInfo("H.264 AAC").height)
        assertNull(SourceMetadataParser.qualityInfo("Film 2024 WEB-DL").height)
        assertNull(SourceMetadataParser.qualityInfo("AAC 320 kbps").height)
        assertNull(SourceMetadataParser.qualityInfo("HD").height)
        assertEquals(1080, SourceMetadataParser.qualityInfo("Full HD WEB-DL").height)
        assertEquals(2160, SourceMetadataParser.qualityInfo("4K HDR BluRay").height)
        assertEquals(1080, SourceMetadataParser.qualityInfo("1920x804 WEB-DL").height)
        assertEquals(2160, SourceMetadataParser.qualityInfo("3840x1604 WEB-DL").height)
        val info = SourceMetadataParser.qualityInfo("Dune.2021.MULTI.1080p.WEB-DL.x265.HDR")
        assertEquals(1080, info.height)
        assertEquals("WEB-DL", info.profile)
        assertEquals("HEVC", info.codec)
        assertEquals(true, info.hdr)
    }
}
