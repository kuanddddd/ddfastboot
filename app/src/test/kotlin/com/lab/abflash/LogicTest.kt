package com.lab.abflash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64

class LogicTest {
    @Test
    fun parsesFastbootPartitionList() {
        val text = """
            INFO partition-size:boot_a: 0x0000000004000000
            INFO partition-size:boot_b: 0x0000000004000000
            INFO partition-size:dtbo_a: 0x0000000001000000
            INFO partition-size:vbmeta_a: 0x0000000000002000
            INFO partition-type:boot_a: raw
            INFO partition-size:userdata: 0x0000001000000000
            INFO all: Done
        """.trimIndent()
        val parts = FastbootUsb.parsePartitions(text)
        assertEquals(
            listOf("boot_a", "boot_b", "dtbo_a", "userdata", "vbmeta_a"),
            parts.map { it.name },
        )
        assertEquals(0x4000000L, parts.first { it.name == "boot_a" }.size)
        assertEquals(0x2000L, parts.first { it.name == "vbmeta_a" }.size)
        assertEquals(0x1000000000L, parts.first { it.name == "userdata" }.size)
    }

    @Test
    fun ignoresMalformedPartitionLines() {
        val parts = FastbootUsb.parsePartitions(
            """
                INFO partition-size:boot_a
                INFO partition-type:boot_a: raw
                INFO nothing
            """.trimIndent(),
        )
        assertTrue(parts.isEmpty())
    }

    @Test
    fun parsesFastbootNumbers() {
        assertEquals(0x10000000L, FastbootUsb.parseNumber("0x10000000"))
        assertEquals(20480L, FastbootUsb.parseNumber("20480"))
        assertEquals(0xdeadbeefL, FastbootUsb.parseNumber("deadbeef"))
        assertEquals(null, FastbootUsb.parseNumber(""))
        assertEquals(null, FastbootUsb.parseNumber("nope"))
    }

    @Test
    fun formatsBytes() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("1.0 KB", formatBytes(1024))
        assertEquals("2.0 MB", formatBytes(2L * 1024 * 1024))
    }

    @Test
    fun validatesPartitionNames() {
        assertTrue(ImageUtils.isValidPartitionName("mcupm_a"))
        assertTrue(ImageUtils.isValidPartitionName("boot"))
        assertFalse(ImageUtils.isValidPartitionName("boot;rm -rf /"))
        assertFalse(ImageUtils.isValidPartitionName(""))
    }

    @Test
    fun confirmationConstantsMatchSpec() {
        assertEquals("我已自愿承担所有后果", CONFIRM_PHRASE)
        assertEquals("/sdcard/Download/fenqubeifen", BACKUP_DIR)
    }

    @Test
    fun adbPublicKeyBlobIsAnAndroidPublicKey() {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048)
        val key = generator.generateKeyPair().public as RSAPublicKey
        val payload = AdbUsb.adbPublicKeyPayload(key)
        val text = String(payload, Charsets.US_ASCII)
        assertTrue(text.endsWith("\u0000"))
        val content = text.trimEnd('\u0000')
        val (encoded, suffix) = content.split(' ', limit = 2)
        assertEquals("dsh@android", suffix)
        val blob = Base64.getDecoder().decode(encoded)
        assertEquals(524, blob.size)
        val buffer = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, buffer.int)
        val n0inv = buffer.int
        val modulusBytes = ByteArray(256)
        buffer.get(modulusBytes)
        val rrBytes = ByteArray(256)
        buffer.get(rrBytes)
        assertEquals(65537, buffer.int)
        assertEquals(key.modulus, BigInteger(1, modulusBytes.reversedArray()))
        val n0 = key.modulus.and(BigInteger.valueOf(0xffffffffL)).toLong()
        val inverse = BigInteger.valueOf(n0)
            .modInverse(BigInteger.ONE.shiftLeft(32))
            .toLong()
        val expectedN0Inv = ((0x100000000L - inverse) and 0xffffffffL).toInt()
        assertEquals(expectedN0Inv, n0inv)
        val rr = BigInteger.ONE.shiftLeft(4096).mod(key.modulus)
        assertEquals(rr, BigInteger(1, rrBytes.reversedArray()))
    }
}
