package com.darkflix.tv.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DashManifestFilterTest {
    private val manifest = """
        <?xml version="1.0" encoding="UTF-8"?>
        <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static">
          <Period>
            <AdaptationSet contentType="video">
              <SegmentTemplate media="v-${'$'}RepresentationID${'$'}-${'$'}Number${'$'}.m4s"/>
              <Representation id="v1080" width="1920" height="800" bandwidth="5000"/>
              <Representation id="v720low" width="1280" height="534" bandwidth="2000"/>
              <Representation id="v720" width="1280" height="534" bandwidth="3000"/>
              <Representation id="v480" width="854" height="356" bandwidth="1000"/>
            </AdaptationSet>
            <AdaptationSet mimeType="video/webm">
              <Representation id="other720" width="1280" height="720" bandwidth="1500"/>
            </AdaptationSet>
            <AdaptationSet contentType="video">
              <EssentialProperty schemeIdUri="http://dashif.org/guidelines/trickmode" value="1"/>
              <Representation id="trick" width="1920" height="1080" bandwidth="100"/>
            </AdaptationSet>
            <AdaptationSet mimeType="image/jpeg"><Representation id="thumbs" width="320" height="180"/></AdaptationSet>
            <AdaptationSet contentType="audio" lang="fr">
              <Representation id="fr64" bandwidth="64000"/>
              <Representation id="fr128" bandwidth="128000"/>
            </AdaptationSet>
            <AdaptationSet contentType="audio" lang="en"><Representation id="en" bandwidth="96000"/></AdaptationSet>
            <AdaptationSet contentType="text" lang="fr"><Representation id="sub" bandwidth="100"/></AdaptationSet>
          </Period>
        </MPD>
    """.trimIndent()

    private fun kept(height: Int?): List<String> {
        val text = String(DashManifestFilter.rewriteForDownload(manifest.toByteArray(), height))
        return Regex("""<Representation[^>]*?\sid="([^"]+)"""").findAll(text).map { it.groupValues[1] }.toList()
    }

    @Test
    fun `one video representation of the chosen height and one audio per language are kept`() {
        assertEquals(listOf("v720", "fr128", "en", "sub"), kept(720))
        assertEquals(listOf("v1080", "fr128", "en", "sub"), kept(null))
        assertEquals(listOf("v480", "fr128", "en", "sub"), kept(360))
    }

    @Test
    fun `subtitled French drops the French audio sets when another audio exists`() {
        fun audio(text: String) = Regex("""<Representation[^>]*?\sid="(fr128|en)"""").findAll(text).map { it.groupValues[1] }.toList()
        val vost = String(DashManifestFilter.rewriteForDownload(manifest.toByteArray(), 720, "VOSTFR"))
        assertEquals(listOf("en"), audio(vost))
        assertEquals(listOf("fr128", "en"), audio(String(DashManifestFilter.rewriteForDownload(manifest.toByteArray(), 720, "VF"))))
        val frenchOnly = manifest.replace(Regex("""<AdaptationSet contentType="audio" lang="en">.*</AdaptationSet>"""), "")
        assertEquals(listOf("fr128"), audio(String(DashManifestFilter.rewriteForDownload(frenchOnly.toByteArray(), 720, "VOSTFR"))))
    }

    @Test
    fun `segment templates survive and other bytes are left alone`() {
        val text = String(DashManifestFilter.rewriteForDownload(manifest.toByteArray(), 720))
        assertEquals(true, "v-${'$'}RepresentationID${'$'}-${'$'}Number${'$'}.m4s" in text)
        val segment = byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112, -1, -2)
        assertArrayEquals(segment, DashManifestFilter.rewriteForDownload(segment, 720))
    }
}
