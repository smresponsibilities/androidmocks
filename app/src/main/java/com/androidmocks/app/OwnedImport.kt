package com.androidmocks.app

import java.io.InputStream

/** Transfer the imported resource only after the provider stream has closed.
 * A close failure after ingest must not lose the uncommitted media lease.
 */
internal fun <T:AutoCloseable> withOwnedImport(source:()->InputStream, ingest:(InputStream)->T):T {
    var owned:T?=null
    try {
        source().use { input -> owned=ingest(input) }
        return requireNotNull(owned)
    } catch(failure:Throwable) {
        try { owned?.close() }
        catch(cleanup:Throwable) { if(cleanup!==failure) failure.addSuppressed(cleanup) }
        throw failure
    }
}
