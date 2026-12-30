package com.nuvio.app.features.cloudstream

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudStreamNativeSettingsTest {
    private fun fixture(vararg values: String): ByteArray {
        val strings = values.map { value ->
            require(value.length < 128)
            byteArrayOf(value.length.toByte()) + value.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        }
        val table = 112
        val start = table + strings.size * 4
        val bytes = ByteArray(start + strings.sumOf { it.size })
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0x20, bytes.size)
        buffer.putInt(0x24, 112)
        buffer.putInt(0x28, 0x12345678)
        buffer.putInt(0x38, strings.size)
        buffer.putInt(0x3c, table)
        var pos = start
        strings.forEachIndexed { i, data ->
            buffer.putInt(table + i * 4, pos)
            data.copyInto(bytes, pos)
            pos += data.size
        }
        return bytes
    }

    private fun withPackage(bytes: ByteArray, block: (File) -> Unit) {
        val file = File.createTempFile("settings-fixture", ".cs3")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(bytes)
                zip.closeEntry()
            }
            block(file)
        } finally { file.delete() }
    }

    @Test fun boundedScannerFindsSettingsWithoutLoadingAnyClasses() {
        withPackage(fixture("setOpenSettings", "ExamplePrefs", "provider_concurrency", "Lsample/ProvidersListKt;")) { file ->
            val result = CloudStreamDexSettingsIndex.scanPackage(file, "Example")
            assertTrue(result.complete)
            assertTrue(result.referencesSettingsSetter)
            assertEquals(listOf("ExamplePrefs"), result.preferenceFiles)
            assertTrue("provider_concurrency" in result.preferenceKeys)
            assertEquals(listOf("sample.ProvidersListKt"), result.providerListClasses)
        }
    }

    @Test fun malformedStringTableNeverReportsASettingsCallback() {
        val bytes = fixture("setOpenSettings")
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(112, Int.MAX_VALUE)
        withPackage(bytes) { file ->
            val result = CloudStreamDexSettingsIndex.scanPackage(file, "Example")
            assertFalse(result.complete)
            assertFalse(result.referencesSettingsSetter)
        }
    }

    @Test fun largeCompressedDexIsRejectedBeforeInflation() {
        val file = File.createTempFile("large-settings-fixture", ".cs3")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                val chunk = ByteArray(64 * 1024)
                repeat(513) { zip.write(chunk) } // 32 MiB + one chunk
                zip.closeEntry()
            }
            val result = CloudStreamDexSettingsIndex.scanPackage(file, "Example")
            assertFalse(result.complete)
            assertFalse(result.referencesSettingsSetter)
        } finally { file.delete() }
    }

    @Test fun resolvesDependencyWithinRequestersRepoAndRejectsAmbiguity() {
        val a = CloudStreamDependencyResolution.Candidate("repo-a#ExampleProvider", "ExampleProvider", "repo-a", "/a/1.cs3", "https://a/1.cs3")
        val b = CloudStreamDependencyResolution.Candidate("repo-b#ExampleProvider", "ExampleProvider", "repo-b", "/b/1.cs3", "https://b/1.cs3")
        val candidates = listOf(a, b)
        assertNull(CloudStreamDependencyResolution.resolve("Example", null, candidates))
        assertEquals(b, CloudStreamDependencyResolution.resolve("Example", "repo-b", candidates))
        assertEquals(a, CloudStreamDependencyResolution.resolve(a.id, "repo-b", candidates))
        assertEquals(a, CloudStreamDependencyResolution.resolve(a.path, "repo-b", candidates))
        assertNull(CloudStreamDependencyResolution.resolve("https://wrong/1.cs3", "repo-a", candidates))
    }
}
