package com.androidmocks.app

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class OwnedImportTest {
    private class Lease(private val failure:Throwable?=null):AutoCloseable {
        var closes=0
        override fun close() { closes++; failure?.let { throw it } }
    }
    private class Provider(private val failure:Throwable?=null):ByteArrayInputStream(byteArrayOf(1,2,3)) {
        var closes=0
        override fun close() { closes++; failure?.let { throw it } }
    }

    @Test fun successfulCloseTransfersLeaseToCaller() {
        val stream=Provider()
        val lease=Lease()
        val result=withOwnedImport({stream}) { input ->
            check(input.read()==1)
            lease
        }
        check(result===lease && stream.closes==1 && lease.closes==0)
        result.close()
        check(lease.closes==1)
    }

    @Test fun closeFailureRetiresImportedLease() {
        val failure=IOException("provider close failed")
        val stream=Provider(failure)
        val lease=Lease()
        check(runCatching { withOwnedImport({stream}) { lease } }.exceptionOrNull()===failure)
        check(stream.closes==1 && lease.closes==1)
    }

    @Test fun cleanupFailurePreservesPrimary() {
        val failure=IOException("provider close failed")
        val cleanup=IOException("lease cleanup failed")
        val stream=Provider(failure)
        val lease=Lease(cleanup)
        check(runCatching { withOwnedImport({stream}) { lease } }.exceptionOrNull()===failure)
        check(failure.suppressed.single()===cleanup && lease.closes==1)
    }

    @Test fun ingestFailureClosesStreamAndPreservesBothErrors() {
        val failure=IOException("ingest failed")
        val cleanup=IOException("provider close failed")
        val stream=Provider(cleanup)
        check(runCatching { withOwnedImport<Lease>({stream}) { throw failure } }.exceptionOrNull()===failure)
        check(stream.closes==1 && failure.suppressed.single()===cleanup)
    }

    @Test fun providerOpenFailureNeverStartsIngest() {
        val failure=IOException("provider open failed")
        var started=false
        check(runCatching { withOwnedImport({throw failure}) { started=true; Lease() } }.exceptionOrNull()===failure)
        check(!started)
    }
}
