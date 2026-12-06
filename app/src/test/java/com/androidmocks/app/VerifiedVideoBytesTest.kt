package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.file.Files

class VerifiedVideoBytesTest {
    private fun withStage(test: (File) -> Unit) {
        val dir = Files.createTempDirectory("verified-video-test").toFile()
        try { test(File(dir, "stage.mp4")) } finally { dir.deleteRecursively() }
    }

    @Test fun exactBytesAndKnownHash() = withStage { file ->
        file.writeText("abc")
        val token = VerifiedVideoBytes.identify(file)
        assertEquals(3L, token.length)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", token.sha256)
        val pending = ByteArrayOutputStream()
        token.copyToPending(file, pending)
        assertArrayEquals(file.readBytes(), pending.toByteArray())
    }

    @Test fun sameLengthCorruptionCannotCommit() = withStage { file ->
        file.writeText("abc")
        val token = VerifiedVideoBytes.identify(file)
        file.writeText("abd")
        assertTrue(runCatching { token.copyToPending(file, ByteArrayOutputStream()) }.isFailure)
    }

    @Test fun changedLengthAndEmptyInputFail() = withStage { file ->
        file.writeText("")
        assertTrue(runCatching { VerifiedVideoBytes.identify(file) }.isFailure)
        file.writeText("abc")
        val token = VerifiedVideoBytes.identify(file)
        file.appendText("d")
        val pending = ByteArrayOutputStream()
        assertTrue(runCatching { token.copyToPending(file, pending) }.isFailure)
        assertEquals(0, pending.size())
    }

    @Test fun cancellationAndWriteFailureNeverReturnSuccess() = withStage { file ->
        file.writeBytes(ByteArray(150_000) { (it % 251).toByte() })
        val token = VerifiedVideoBytes.identify(file)
        var checks = 0
        val pending = ByteArrayOutputStream()
        assertTrue(runCatching { token.copyToPending(file, pending) { ++checks >= 2 } }.exceptionOrNull() is InterruptedIOException)
        assertTrue(pending.size() in 1 until file.length().toInt())
        val broken = object : OutputStream() {
            override fun write(b: Int) { throw IOException("destination failed") }
        }
        assertTrue(runCatching { token.copyToPending(file, broken) }.isFailure)
    }

    @Test fun cancellationDuringHashIsExplicitAndLeavesSourceUnchanged() = withStage { file ->
        val original = ByteArray(150_000) { (it % 251).toByte() }
        file.writeBytes(original)
        var checks = 0
        val failure = runCatching { VerifiedVideoBytes.identify(file) { ++checks >= 2 } }.exceptionOrNull()
        assertTrue(failure is InterruptedIOException)
        assertEquals(2, checks)
        assertArrayEquals(original, file.readBytes())
        assertEquals(original.size.toLong(), VerifiedVideoBytes.identify(file).length)
    }

    @Test fun symlinkIsNotAStage() = withStage { file ->
        file.writeText("abc")
        val link = File(file.parentFile, "link.mp4")
        Files.createSymbolicLink(link.toPath(), file.toPath())
        assertTrue(runCatching { VerifiedVideoBytes.identify(link) }.isFailure)
    }
}
