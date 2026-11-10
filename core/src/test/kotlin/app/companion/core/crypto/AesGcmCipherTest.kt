package app.companion.core.crypto

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import javax.crypto.KeyGenerator
import javax.crypto.spec.SecretKeySpec

class AesGcmCipherTest : StringSpec({
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val cipher = AesGcmCipher({ key })

    "round trip, random IV prepended" {
        val plain = "запись сессии".toByteArray()
        val a = cipher.encrypt(plain)
        val b = cipher.encrypt(plain)
        a.bytes.size shouldBe AesGcmCipher.IV_BYTES + plain.size + AesGcmCipher.TAG_BITS / 8
        a shouldNotBe b
        cipher.decrypt(a).toList() shouldBe plain.toList()
        cipher.decrypt(cipher.encrypt(ByteArray(0))).size shouldBe 0
    }

    "tampered ciphertext, IV or tag fails" {
        val sealed = cipher.encrypt(ByteArray(64) { it.toByte() }).bytes
        for (i in listOf(0, AesGcmCipher.IV_BYTES, sealed.size - 1)) {
            val t = sealed.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            shouldThrow<RecordCipherException> { cipher.decrypt(Sealed(t)) }
        }
        shouldThrow<RecordCipherException> { cipher.decrypt(Sealed(sealed.copyOf(10))) }
    }

    "wrong key fails, non-256-bit key rejected" {
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = cipher.encrypt(byteArrayOf(1, 2, 3))
        shouldThrow<RecordCipherException> { AesGcmCipher({ other }).decrypt(sealed) }
        shouldThrow<IllegalArgumentException> {
            AesGcmCipher({ SecretKeySpec(ByteArray(16), "AES") }).encrypt(byteArrayOf(1))
        }
    }
})
