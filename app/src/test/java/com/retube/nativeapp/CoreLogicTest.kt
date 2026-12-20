package com.retube.nativeapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the pure parsing / identity logic that the whole app
 * (search, profiles, banners, offline library) depends on.
 */
class CoreLogicTest {

    @Test
    fun computeGoogleUidIsStableAndTruncated() {
        // SHA-256("John Doe|@johndoe") first 12 hex chars, prefixed rtm_ — must
        // never drift, otherwise every account would get a new cloud uid / lose friends.
        assertEquals("rtm_45a372e286bb", CloudApi.computeGoogleUid("John Doe", "@johndoe"))
        assertEquals(16, CloudApi.computeGoogleUid("John Doe", "@johndoe").length)
        assertTrue(CloudApi.computeGoogleUid("John Doe", "@johndoe").startsWith("rtm_"))
        assertNotEquals(
            CloudApi.computeGoogleUid("John Doe", "@johndoe"),
            CloudApi.computeGoogleUid("Jane Doe", "@johndoe")
        )
    }

    @Test
    fun resolveAssetUrlMapsAndroidAssets() {
        assertEquals(
            "file:///android_asset/banners/fmetro.svg",
            resolveAssetUrl("/assets/banners/fmetro.svg")
        )
        assertEquals(
            "file:///android_asset/stickers/x.png",
            resolveAssetUrl("assets/stickers/x.png")
        )
        // Non-asset urls (http, offline covers) must pass through untouched.
        assertEquals("https://example.com/a.png", resolveAssetUrl("https://example.com/a.png"))
        assertEquals("/api/offline/cover/abc", resolveAssetUrl("/api/offline/cover/abc"))
    }

    @Test
    fun trackJsonRoundTrip() {
        val json = Json { ignoreUnknownKeys = true }
        val original = Track(
            id = "dQw4w9WgXcQ",
            title = "Song & \"Title\"",
            artist = "Artist",
            thumb = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            duration = "3:33",
            setVideoId = "svid123"
        )
        val encoded = json.encodeToString(Track.serializer(), original)
        val decoded = json.decodeFromString(Track.serializer(), encoded)
        assertEquals(original, decoded)
        // Unknown future fields from the API must be ignored, not crash.
        val withExtra = encoded.removeSuffix("}") + ",\"future_field\":true}"
        assertEquals(original, json.decodeFromString(Track.serializer(), withExtra))
    }

    @Test
    fun runsTextPrefersRunsThenSimpleText() {
        val runs = Json.parseToJsonElement(
            """{"runs":[{"text":"Hello "},{"text":"World"}]}"""
        ) as JsonObject
        assertEquals("Hello World", InnerTube.runsText(runs))

        val simple = Json.parseToJsonElement("""{"simpleText":"Only"}""") as JsonObject
        assertEquals("Only", InnerTube.runsText(simple))

        val fallback = Json.parseToJsonElement(
            """{"runs":[],"simpleText":"Fallback"}"""
        ) as JsonObject
        assertEquals("Fallback", InnerTube.runsText(fallback))

        assertEquals("", InnerTube.runsText(null))
    }

    @Test
    fun bestThumbTakesLargestLastThumbnail() {
        val obj = Json.parseToJsonElement(
            """{"thumbnails":[{"url":"https://a/1.jpg"},{"url":"https://a/2.jpg"}]}"""
        ) as JsonObject
        assertEquals("https://a/2.jpg", InnerTube.bestThumb(obj))
        assertEquals("", InnerTube.bestThumb(null))
    }

    @Test
    fun findVideoIdOnlyAcceptsElevenCharIds() {
        val obj = Json.parseToJsonElement(
            """{"videoId":"short","nested":{"videoId":"dQw4w9WgXcQ"}}"""
        ) as JsonObject
        assertEquals("dQw4w9WgXcQ", InnerTube.findVideoId(obj))
        assertNull(InnerTube.findVideoId(Json.parseToJsonElement("""{"videoId":"nope"}""")))
    }
}
