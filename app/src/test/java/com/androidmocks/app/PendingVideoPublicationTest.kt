package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files

class PendingVideoPublicationTest {
    private class Destination : PendingVideoDestination<String> {
        val data = ByteArrayOutputStream()
        val events = mutableListOf<String>()
        var corrupt = false
        var failWrite = false
        var failCommit = false
        var failRollback = false
        override fun openWrite(): OutputStream {
            events.add("write")
            return object : OutputStream() {
                override fun write(b: Int) {
                    if (failWrite) throw IOException("write failed")
                    data.write(b)
                }
                override fun close() { events.add("close") }
            }
        }
        override fun openRead(): ByteArrayInputStream {
            events.add("read")
            val bytes = data.toByteArray()
            if (corrupt) bytes[0] = (bytes[0].toInt() xor 1).toByte()
            return ByteArrayInputStream(bytes)
        }
        override fun commit(): String {
            events.add("commit")
            if (failCommit) throw IOException("commit failed")
            return "published"
        }
        override fun rollback() {
            events.add("rollback")
            if (failRollback) throw IOException("rollback failed")
        }
    }

    private fun withStage(test: (File, VerifiedVideoBytes) -> Unit) {
        val dir = Files.createTempDirectory("pending-video").toFile()
        try {
            val stage = File(dir, "stage.mp4").apply { writeText("abc") }
            test(stage, VerifiedVideoBytes.identify(stage))
        } finally { dir.deleteRecursively() }
    }

    @Test fun closesAndReadsBeforeCommit() = withStage { file, identity ->
        val dest = Destination()
        assertEquals("published", PendingVideoPublication.publish(file, identity) { dest })
        assertEquals(listOf("write","close","read","commit"), dest.events)
    }

    @Test fun sourceOrDestinationCorruptionRollsBack() = withStage { file, identity ->
        val corruptDest = Destination().apply { corrupt = true }
        assertTrue(runCatching { PendingVideoPublication.publish(file, identity) { corruptDest } }.isFailure)
        assertEquals(listOf("write","close","read","rollback"), corruptDest.events)
        file.writeText("abd")
        val dest = Destination()
        assertTrue(runCatching { PendingVideoPublication.publish(file, identity) { dest } }.isFailure)
        assertEquals(listOf("write","close","rollback"), dest.events)
    }

    @Test fun writeAndCommitFailureRollBack() = withStage { file, identity ->
        val write = Destination().apply { failWrite = true }
        assertTrue(runCatching { PendingVideoPublication.publish(file, identity) { write } }.isFailure)
        assertEquals(listOf("write","close","rollback"), write.events)
        val commit = Destination().apply { failCommit = true }
        assertTrue(runCatching { PendingVideoPublication.publish(file, identity) { commit } }.isFailure)
        assertEquals(listOf("write","close","read","commit","rollback"), commit.events)
    }

    @Test fun cancellationBeforeInsertAndAfterRead() = withStage { file, identity ->
        var created = false
        assertTrue(runCatching {
            PendingVideoPublication.publish(file, identity, { true }) {
                created = true
                Destination()
            }
        }.isFailure)
        assertFalse(created)
        val dest = Destination()
        var reads = 0
        assertTrue(runCatching {
            PendingVideoPublication.publish(file, identity, {
                "read" in dest.events && ++reads >= 4
            }) { dest }
        }.isFailure)
        assertEquals(listOf("write","close","read","rollback"), dest.events)
    }

    @Test fun rollbackFailurePreservesPrimaryFailure() = withStage { file, identity ->
        val dest = Destination().apply { failCommit = true; failRollback = true }
        val error = runCatching { PendingVideoPublication.publish(file, identity) { dest } }.exceptionOrNull()
        assertEquals("commit failed", error?.message)
        assertEquals("rollback failed", error?.suppressed?.single()?.message)
    }
}
