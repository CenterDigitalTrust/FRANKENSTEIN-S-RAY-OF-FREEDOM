package app.companion.data.crypto

import app.companion.core.record.StorageFailure
import java.io.IOException
import java.security.InvalidKeyException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyErrorsTest {

    @Test
    fun keyErrorsAreKeyUnavailable() {
        listOf(
            InvalidKeyException("invalidated"),
            UnrecoverableKeyException("gone"),
            ProviderException("keystore down"),
            KeyUnavailableException("missing"),
        ).forEach { assertEquals(it.toString(), KeyErrorKind.KEY_UNAVAILABLE, KeyErrors.classify(it)) }
    }

    @Test
    fun badTagMeansTampered() {
        assertEquals(KeyErrorKind.TAMPERED, KeyErrors.classify(AEADBadTagException("tag mismatch")))
    }

    @Test
    fun causeChainIsInspected() {
        val wrapped = IllegalStateException("outer", IOException("mid", UnrecoverableKeyException("inner")))
        assertEquals(KeyErrorKind.KEY_UNAVAILABLE, KeyErrors.classify(wrapped))
        assertEquals(StorageFailure.KEY_UNAVAILABLE, KeyErrors.storageFailureOf(wrapped))
    }

    @Test
    fun unrelatedErrorIsOther() {
        assertEquals(KeyErrorKind.OTHER, KeyErrors.classify(IOException("disk")))
        assertNull(KeyErrors.storageFailureOf(IOException("disk")))
    }
}
