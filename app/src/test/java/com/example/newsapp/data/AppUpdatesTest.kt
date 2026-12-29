package com.example.newsapp.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdatesTest {
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val json = """
        {
          "draft": false,
          "prerelease": false,
          "tag_name": "v2.10.0",
          "body": "改进阅读体验",
          "assets": [
            {"name": "update.json", "state": "uploaded"},
            {"name": "JianYue-2.10.0.apk", "state": "uploaded", "digest": "sha256:$hash", "size": 3}
          ]
        }
    """.trimIndent()

    @Test fun comparesNumericSegmentsAndTreatsMissingPatchAsZero() {
        val update = requireNotNull(availableUpdate(json, "2.9.9"))
        assertEquals("2.10.0", update.version)
        assertEquals("改进阅读体验", update.notes)
        assertEquals("https://github.com/DeepSpace98/JianYue/releases/download/v2.10.0/JianYue-2.10.0.apk", update.apkUrl)
        assertNull(availableUpdate(json, "2.10"))
        assertNull(availableUpdate(json, "2.10.0"))
        assertNull(availableUpdate(json, "2.10.1"))
        assertNull(availableUpdate(json, "3.0"))
    }

    @Test fun ignoresUnpublishedBuildsAndRejectsUntrustedAssetNames() {
        assertNull(availableUpdate(json.replace("\"draft\": false", "\"draft\": true"), "2.0"))
        assertNull(availableUpdate(json.replace("\"prerelease\": false", "\"prerelease\": true"), "2.0"))
        assertThrows(IllegalArgumentException::class.java) { availableUpdate(json.replace("v2.10.0", "v2/../3"), "2.0") }
        assertThrows(NoSuchElementException::class.java) { availableUpdate(json.replace("JianYue-", "Other-"), "2.0") }
        assertThrows(NoSuchElementException::class.java) { availableUpdate(json.replace("uploaded", "starter"), "2.0") }
        assertThrows(IllegalArgumentException::class.java) { availableUpdate(json.replace(hash, "invalid"), "2.0") }
    }

    @Test fun verifiesBytesAndRejectsTamperedTruncatedOrOversizedPackages() {
        val update = requireNotNull(availableUpdate(json, "2.1.1"))
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        runBlocking { copyVerifiedApk("abc".byteInputStream(), output, update) { progress.add(it) } }
        assertEquals("abc", output.toString("UTF-8"))
        assertEquals(100, progress.last())
        for (bad in listOf("abd", "ab", "abcd")) {
            assertThrows(IOException::class.java) {
                runBlocking { copyVerifiedApk(bad.byteInputStream(), ByteArrayOutputStream(), update) {} }
            }
        }
    }
}
