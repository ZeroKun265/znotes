package com.zerokun265.znotes.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoSiteControlsTest {

    @Test
    fun detectsWebexSubdomainsAndRoot() {
        assertEquals(VideoSiteId.WEBEX, VideoSiteControls.detectSite("https://acme.webex.com/recordingservice/sites/acme/recording/123")?.id)
        assertEquals(VideoSiteId.WEBEX, VideoSiteControls.detectSite("https://eu.meet.webex.com/webappng/sites/uni/playback")?.id)
        assertEquals(VideoSiteId.WEBEX, VideoSiteControls.detectSite("http://WEBEX.COM/play")?.id)
        assertEquals(VideoSiteId.WEBEX, VideoSiteControls.detectSite("https://uni.webex.com:443/path?speed=1")?.id)
    }

    @Test
    fun rejectsNonWebexUrls() {
        assertNull(VideoSiteControls.detectSite("https://m.youtube.com/watch?v=123"))
        assertNull(VideoSiteControls.detectSite("https://notwebex.com/video"))
        assertNull(VideoSiteControls.detectSite("https://webex.com.evil.org/video"))
        assertNull(VideoSiteControls.detectSite(""))
        assertNull(VideoSiteControls.detectSite(null))
    }

    @Test
    fun matchesHostPatternsAccurately() {
        assertTrue(VideoSiteControls.matchesHostPattern("sub.webex.com", "*.webex.com"))
        assertTrue(VideoSiteControls.matchesHostPattern("webex.com", "*.webex.com"))
        assertFalse(VideoSiteControls.matchesHostPattern("fakewebex.com", "*.webex.com"))
        assertFalse(VideoSiteControls.matchesHostPattern("webex.com.attacker.net", "*.webex.com"))
    }

    @Test
    fun clampsAndFormatsPlaybackSpeeds() {
        assertEquals(0.25f, VideoSiteControls.clampSpeed(0.05f))
        assertEquals(4.0f, VideoSiteControls.clampSpeed(10f))
        assertEquals(1.25f, VideoSiteControls.clampSpeed(1.254f))
        assertEquals(1.0f, VideoSiteControls.clampSpeed(Float.NaN))

        assertEquals("1×", VideoSiteControls.formatSpeed(1.0f))
        assertEquals("1.25×", VideoSiteControls.formatSpeed(1.25f))
        assertEquals("1.5×", VideoSiteControls.formatSpeed(1.5f))
        assertEquals("0.75×", VideoSiteControls.formatSpeed(0.75f))
    }

    @Test
    fun buildsPlaybackRateJsWithClampedRate() {
        val js = VideoSiteControls.buildSetPlaybackRateJs(1.25f)
        assertTrue(js.contains("var rate = 1.25;"))
        assertTrue(js.contains("playbackRate = rate"))
        assertTrue(js.contains("querySelectorAll('video')"))
    }

    @Test
    fun excludedMoveFolderIdsIncludesSubtree() {
        val lib = Library()
        val a = lib.createFolder("A")
        val b = lib.createFolder("B", parentId = a.id)
        val c = lib.createFolder("C", parentId = b.id)
        val d = lib.createFolder("D")

        val excluded = lib.excludedMoveFolderIds(setOf(a.id))
        assertTrue(a.id in excluded)
        assertTrue(b.id in excluded)
        assertTrue(c.id in excluded)
        assertFalse(d.id in excluded)
        assertNotNull(lib.folder(d.id))
    }
}
