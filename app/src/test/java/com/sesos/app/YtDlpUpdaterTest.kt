package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URL
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class YtDlpUpdaterTest {
    private fun zip(version: String?, withMain: Boolean = true, pad: Int = 300_000): File {
        val f = File.createTempFile("ytdlp", ".zip")
        f.deleteOnExit()
        ZipOutputStream(f.outputStream()).use { z ->
            if (withMain) { z.putNextEntry(ZipEntry("__main__.py")); z.write("print(1)".toByteArray()); z.closeEntry() }
            z.putNextEntry(ZipEntry("yt_dlp/__init__.py")); z.write("x=1".toByteArray()); z.closeEntry()
            if (version != null) {
                z.putNextEntry(ZipEntry("yt_dlp/version.py")); z.write("__version__ = '$version'\n".toByteArray()); z.closeEntry()
            }
            z.putNextEntry(ZipEntry("yt_dlp/blob.bin")); z.write(ByteArray(pad).also { Random(1).nextBytes(it) }); z.closeEntry()
        }
        return f
    }

    @Test fun parsesChecksumFiles() {
        val a = "a".repeat(64); val b = "B".repeat(64)
        val m = YtDlpUpdater.parseSums("$a  yt-dlp\n$b *yt-dlp.exe\nnot a checksum line\n")
        assertEquals(a, m["yt-dlp"])
        assertEquals("b".repeat(64), m["yt-dlp.exe"])
        assertEquals(2, m.size)
    }

    @Test fun versionOrder() {
        assertTrue(YtDlpUpdater.isNewer("2025.11.12", "2025.10.30"))
        assertTrue(YtDlpUpdater.isNewer("2025.11.12.1", "2025.11.12"))
        assertFalse(YtDlpUpdater.isNewer("2025.11.12", "2025.11.12"))
        assertFalse(YtDlpUpdater.isNewer("2025.10.30", "2025.11.12"))
    }

    @Test fun readsTheVersionFromSource() {
        assertEquals("2025.11.12", YtDlpUpdater.versionFromSource("__version__ = '2025.11.12'"))
        assertEquals("2025.11.12.232748", YtDlpUpdater.versionFromSource("__version__ = \"2025.11.12.232748\""))
        assertNull(YtDlpUpdater.versionFromSource("nothing here"))
    }

    @Test fun onlyACompleteYtDlpPackageHasAVersion() {
        assertEquals("2025.11.12", YtDlpUpdater.versionFromZip(zip("2025.11.12")))
        assertNull(YtDlpUpdater.versionFromZip(zip("2025.11.12", withMain = false)))
        assertNull(YtDlpUpdater.versionFromZip(zip(null)))
        assertNull(YtDlpUpdater.versionFromZip(zip("2025.11.12", pad = 10)))
        assertNull(YtDlpUpdater.versionFromZip(File("/no/such/file")))
    }

    @Test fun checksumMatchesKnownValue() {
        val f = File.createTempFile("abc", ".txt"); f.deleteOnExit(); f.writeText("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", YtDlpUpdater.sha256(f))
    }

    @Test fun onlyGithubHostsOverHttpsAreAllowed() {
        assertTrue(YtDlpUpdater.isAllowedHost(URL("https://github.com/yt-dlp/yt-dlp/releases")))
        assertTrue(YtDlpUpdater.isAllowedHost(URL("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")))
        assertTrue(YtDlpUpdater.isAllowedHost(URL("https://objects.githubusercontent.com/a")))
        assertFalse(YtDlpUpdater.isAllowedHost(URL("http://github.com/a")))
        assertFalse(YtDlpUpdater.isAllowedHost(URL("https://github.com.evil.com/a")))
        assertFalse(YtDlpUpdater.isAllowedHost(URL("https://evil.com/github.com")))
    }

    @Test fun readsAnUnpackedPackageDirectory() {
        val d = java.nio.file.Files.createTempDirectory("ytdir").toFile()
        d.deleteOnExit()
        File(d, "yt_dlp").mkdirs()
        File(d, "__main__.py").writeText("print(1)")
        File(d, "yt_dlp/__init__.py").writeText("x=1")
        assertNull(YtDlpUpdater.versionFromDir(d))
        File(d, "yt_dlp/version.py").writeText("__version__ = '2026.11.23'\n")
        assertEquals("2026.11.23", YtDlpUpdater.versionFromDir(d))
        assertEquals("2026.11.23", YtDlpUpdater.versionOf(d))
        assertNull(YtDlpUpdater.versionOf(File(d, "missing")))
        d.deleteRecursively()
    }

    @Test fun readsPackageVersionAlias() {
        assertEquals("2026.12.05", YtDlpUpdater.versionFromSource("_pkg_version = '2026.12.05'"))
    }

    @Test fun readsZipappWithInterpreterLine() {
        val f = File.createTempFile("zipapp", "")
        f.deleteOnExit()
        val bos = java.io.ByteArrayOutputStream()
        bos.write("#!/usr/bin/env python3\n".toByteArray())
        java.util.zip.ZipOutputStream(bos).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("__main__.py")); z.write("print(1)".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("yt_dlp/__init__.py")); z.write("x=1".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("yt_dlp/version.py")); z.write("__version__ = '2026.12.05'\n".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("pad.bin")); z.write(ByteArray(300 * 1024).also { b -> Random(7).nextBytes(b) }); z.closeEntry()
        }
        f.writeBytes(bos.toByteArray())
        assertTrue(YtDlpUpdater.isRunnableZip(f))
        assertEquals("2026.12.05", YtDlpUpdater.versionFromZip(f))
    }
}
