package dev.pocketshare.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {
    @Test
    fun detectsNewerMinorAndPatchVersions() {
        assertTrue(isNewerVersion("1.1.9", "1.1.8"))
        assertTrue(isNewerVersion("1.2.0", "1.1.8"))
        assertTrue(isNewerVersion("2.0", "1.9.9"))
        assertTrue(isNewerVersion("1.1.10", "1.1.9"))
    }

    @Test
    fun rejectsSameAndOlderVersions() {
        assertFalse(isNewerVersion("1.1.8", "1.1.8"))
        assertFalse(isNewerVersion("1.1.7", "1.1.8"))
        assertFalse(isNewerVersion("1.1", "1.1.0"))
        assertFalse(isNewerVersion("not-a-version", "1.1.8"))
    }

    @Test
    fun selectsTheApkForTheDeviceAbi() {
        val assets = listOf("PocketShare-1.2.0-arm64-v8a.apk", "PocketShare-1.2.0-x86_64.apk")
        assertEquals("PocketShare-1.2.0-arm64-v8a.apk", selectApkAsset(assets, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("PocketShare-1.2.0-x86_64.apk", selectApkAsset(assets, listOf("x86_64")))
        assertNull(selectApkAsset(assets, listOf("armeabi-v7a")))
        assertEquals(
            "PocketShare-1.2.0.apk",
            selectApkAsset(listOf("PocketShare-1.2.0.apk"), listOf("arm64-v8a")),
        )
    }

    @Test
    fun stripsPrefixAndSuffix() {
        assertTrue(isNewerVersion("v1.2.0", "1.1.8"))
        assertTrue(isNewerVersion("1.2.0-beta1", "1.1.8"))
    }
}
