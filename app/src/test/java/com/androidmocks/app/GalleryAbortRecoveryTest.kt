package com.androidmocks.app

import org.junit.Assert.*
import org.junit.Test

class GalleryAbortRecoveryTest {
    @Test fun onlySameProjectCancelledAttemptRestoresPriorCheckAtMostOnce() {
        val held=GalleryAbortRecovery<String>()
        held.arm("scene",12L,"old-exact-uri",true)
        assertNull(held.finish("scene",11L,true))
        val earlier=checkNotNull(held.finish("scene",12L,true))
        assertEquals("old-exact-uri",earlier.identity)
        assertTrue(earlier.previousUnconfirmed)
        assertNull(held.finish("scene",12L,true))
    }

    @Test fun laterPublicationOrProjectChangeDoesNotOfferTheOldIdentity() {
        val held=GalleryAbortRecovery<Int>()
        held.arm("scene",12L,27,false)
        assertNull(held.finish("scene",12L,false))
        assertNull(held.finish("scene",12L,true))
        held.arm("scene",13L,27,false)
        assertNull(held.finish("other",13L,true))
        assertNull(held.finish("scene",13L,true))
        held.arm("scene",14L,27,false)
        held.clear()
        assertNull(held.finish("scene",14L,true))
        held.arm("scene",15L,31,false)
        assertFalse(checkNotNull(held.finish("scene",15L,true)).previousUnconfirmed)
    }
}
