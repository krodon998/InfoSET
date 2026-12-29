package com.infoset.home.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

class HomeCryptoTest {
    private val crypto = JcaHomeCrypto
    private val key = ByteArray(32) { it.toByte() }
    private val aad = "archive=fixture/partition=one".toByteArray()
    private fun String.hex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun fails(block: () -> Unit) {
        assertTrue("Invalid stream must fail closed", runCatching(block).isFailure)
    }

    @Test fun independentPythonOpenSslGoldenVectorAndExactEncoding() {
        val expected = ("4953455447434d31202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f" +
            "0000001200c36003b1995b0a005e4413398122e0bbabacec627c8fd11b13e3587f12d160cce3520000000001d220a9b716073a0e03dd41dd9495497a").hex()
        val plain = "native home 金样".toByteArray()
        assertArrayEquals(plain, crypto.open(key, aad, expected))
        val method = crypto.javaClass.getDeclaredMethod("encryptWithSalt", ByteArray::class.java, ByteArray::class.java,
            InputStream::class.java, OutputStream::class.java, ByteArray::class.java)
        method.isAccessible = true
        val out = ByteArrayOutputStream()
        method.invoke(crypto, key, aad, ByteArrayInputStream(plain), out, ByteArray(32) { (32 + it).toByte() })
        assertArrayEquals(expected, out.toByteArray())
    }

    @Test fun hkdfRfc5869AppendixA1() {
        val derive = crypto.javaClass.getDeclaredMethod("hkdf32", ByteArray::class.java, ByteArray::class.java, ByteArray::class.java)
        derive.isAccessible = true
        val value = derive.invoke(crypto, ByteArray(22) { 0x0b }, "000102030405060708090a0b0c".hex(),
            "f0f1f2f3f4f5f6f7f8f9".hex()) as ByteArray
        assertArrayEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf".hex(), value)
    }

    @Test fun authenticatesExactFinalAndRejectsEveryTruncatedPrefixAndTail() {
        val plain = "secret".toByteArray()
        val encrypted = crypto.seal(key,aad,plain)
        assertArrayEquals(plain, crypto.open(key,aad,encrypted))
        for (n in 0 until encrypted.size) fails { crypto.open(key,aad,encrypted.copyOf(n)) }
        fails { crypto.open(key,aad,encrypted + 0.toByte()) }
        for (n in encrypted.indices) {
            val tampered = encrypted.copyOf()
            tampered[n] = (tampered[n].toInt() xor 1).toByte()
            fails { crypto.open(key,aad,tampered) }
        }
        assertArrayEquals(byteArrayOf(), crypto.open(key,aad,crypto.seal(key,aad,byteArrayOf())))
    }

    @Test fun secretsAreSeparateAndWrongAuthorityNeverDecryption() {
        val realmA = crypto.randomKey()
        val realmB = crypto.randomKey()
        val recA = crypto.randomKey()
        val recB = crypto.randomKey()
        val wrappedA = crypto.wrapKey(recA, aad, realmA)
        assertArrayEquals(realmA, crypto.unwrapKey(recA,aad,wrappedA))
        fails { crypto.unwrapKey(recB,aad,wrappedA) }
        fails { crypto.unwrapKey(recA,"wrong realm".toByteArray(),wrappedA) }
        fails { crypto.wrapKey(recA,aad,recA) }
        val sealed = crypto.seal(realmA,aad,"protected".toByteArray())
        fails { crypto.open(realmB,aad,sealed) }
        fails { crypto.open(realmA,"other archive".toByteArray(),sealed) }
        assertFalse(crypto.seal(realmA,aad,byteArrayOf()).contentEquals(crypto.seal(realmA,aad,byteArrayOf())))
    }

    @Test fun exactFrameOrderAndLimits() {
        val plain = ByteArray(2 * crypto.MAX_FRAME + 3) { (it % 251).toByte() }
        val encrypted = crypto.seal(key,aad,plain)
        val frameSize = 5 + crypto.MAX_FRAME + 16
        val swapped = encrypted.copyOfRange(0,40) +
            encrypted.copyOfRange(40+frameSize,40+2*frameSize) +
            encrypted.copyOfRange(40,40+frameSize) +
            encrypted.copyOfRange(40+2*frameSize,encrypted.size)
        fails { crypto.open(key,aad,swapped) }
        assertArrayEquals(plain,crypto.open(key,aad,encrypted))
        fails { crypto.seal(key,aad,ByteArray(crypto.MAX_BYTES+1)) }
    }
}
