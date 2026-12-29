package com.lab.abflash

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.util.Base64
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

class AdbUsb private constructor(
    private val connection: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    private val keyPair: KeyPair,
) : Closeable {

    private data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val data: ByteArray,
    )

    companion object {
        private const val A_CNXN = 0x4e584e43
        private const val A_AUTH = 0x48545541
        private const val A_OPEN = 0x4e45504f
        private const val A_OKAY = 0x59414b4f
        private const val A_CLSE = 0x45534c43
        private const val A_WRTE = 0x45545257

        fun findInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == 0xFF &&
                    iface.interfaceSubclass == 0x42 &&
                    iface.interfaceProtocol == 0x01
                ) return iface
            }
            return null
        }

        fun open(context: Context, device: UsbDevice, manager: UsbManager): AdbUsb {
            val iface = findInterface(device)
                ?: throw UsbFlashingException("未发现 ADB 接口")
            val connection = manager.openDevice(device)
                ?: throw UsbFlashingException("无法打开 USB 设备")
            if (!connection.claimInterface(iface, true)) {
                connection.close()
                throw UsbFlashingException("ADB 接口被占用，claim 失败")
            }
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep
                if (ep.direction == UsbConstants.USB_DIR_OUT) epOut = ep
            }
            if (epIn == null || epOut == null) {
                connection.releaseInterface(iface)
                connection.close()
                throw UsbFlashingException("ADB 接口缺少批量端点")
            }
            return AdbUsb(connection, iface, epIn, epOut, loadOrCreateKey(context))
        }

        private fun loadOrCreateKey(context: Context): KeyPair {
            val privFile = File(context.filesDir, "adb_priv.pk8")
            val pubFile = File(context.filesDir, "adb_pub.der")
            if (privFile.exists() && pubFile.exists()) {
                try {
                    val factory = KeyFactory.getInstance("RSA")
                    val priv = factory.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                    val pub = factory.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                    return KeyPair(pub, priv)
                } catch (_: Throwable) {
                }
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(2048)
            val pair = generator.generateKeyPair()
            privFile.writeBytes(pair.private.encoded)
            pubFile.writeBytes(pair.public.encoded)
            return pair
        }

        private fun littleEndian256(value: BigInteger): ByteArray {
            var src = value.toByteArray()
            if (src.size > 256) src = src.copyOfRange(src.size - 256, src.size)
            val out = ByteArray(256)
            for (i in src.indices) {
                out[i] = src[src.size - 1 - i]
            }
            return out
        }

        internal fun adbPublicKeyPayload(publicKey: PublicKey): ByteArray {
            val rsa = publicKey as RSAPublicKey
            val modulus = rsa.modulus
            val n0 = modulus.and(BigInteger.valueOf(0xffffffffL)).toLong()
            val inv = BigInteger.valueOf(n0)
                .modInverse(BigInteger.ONE.shiftLeft(32))
                .toLong()
            val n0inv = (0x100000000L - inv) and 0xffffffffL
            val rr = BigInteger.ONE.shiftLeft(4096).mod(modulus)
            val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(64)
            buf.putInt(n0inv.toInt())
            buf.put(littleEndian256(modulus))
            buf.put(littleEndian256(rr))
            buf.putInt(rsa.publicExponent.toInt())
            val encoded = Base64.getEncoder().encodeToString(buf.array())
            return "$encoded dsh@android\u0000".toByteArray(Charsets.US_ASCII)
        }

        private fun checksum(data: ByteArray): Int {
            var sum = 0L
            for (b in data) sum += (b.toInt() and 0xff)
            return sum.toInt()
        }
    }

    private var nextLocalId = 1

    private fun writeRaw(data: ByteArray, offset: Int, length: Int, timeoutMs: Int = 5000) {
        var off = offset
        val end = offset + length
        while (off < end) {
            val chunk = minOf(end - off, 16384)
            val n = connection.bulkTransfer(epOut, data, off, chunk, timeoutMs)
            if (n < 0) throw UsbFlashingException("ADB USB 写入失败（errno ${-n}）")
            if (n == 0) throw UsbFlashingException("ADB USB 写入返回 0")
            off += n
        }
    }

    private fun writePacket(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(command)
        header.putInt(arg0)
        header.putInt(arg1)
        header.putInt(data.size)
        header.putInt(checksum(data))
        header.putInt(command.inv())
        val packet = ByteArray(24 + data.size)
        System.arraycopy(header.array(), 0, packet, 0, 24)
        System.arraycopy(data, 0, packet, 24, data.size)
        writeRaw(packet, 0, packet.size)
    }

    private fun readExact(count: Int, timeoutMs: Int): ByteArray {
        val out = ByteArray(count)
        var off = 0
        val deadline = System.currentTimeMillis() + timeoutMs
        while (off < count) {
            val remaining = (deadline - System.currentTimeMillis()).toInt()
            if (remaining <= 0) throw UsbFlashingException("ADB 读取超时")
            val n = connection.bulkTransfer(epIn, out, off, count - off, minOf(remaining, 1000))
            if (n > 0) {
                off += n
            } else if (n < 0) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw UsbFlashingException("ADB 读取超时")
            }
        }
        return out
    }

    private fun readPacket(timeoutMs: Int): AdbPacket {
        val headerBytes = readExact(24, timeoutMs)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = header.int
        val arg0 = header.int
        val arg1 = header.int
        val length = header.int
        header.int // checksum
        val magic = header.int
        if (magic != command.inv()) throw UsbFlashingException("ADB 数据包 magic 错误")
        if (length < 0 || length > 1024 * 1024) throw UsbFlashingException("ADB 数据包长度异常：$length")
        val data = if (length > 0) readExact(length, timeoutMs) else ByteArray(0)
        return AdbPacket(command, arg0, arg1, data)
    }

    fun connect(timeoutMs: Long = 60000) {
        writePacket(A_CNXN, 0x01000001, 4096, "host::\u0000".toByteArray(Charsets.US_ASCII))
        val deadline = System.currentTimeMillis() + timeoutMs
        var tokenCount = 0
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1000)
            val p = readPacket(minOf(remaining, 10000))
            when (p.command) {
                A_CNXN -> return
                A_AUTH -> {
                    when (p.arg0) {
                        1 -> {
                            tokenCount++
                            if (tokenCount == 1) {
                                val signature = Signature.getInstance("SHA1withRSA").run {
                                    initSign(keyPair.private)
                                    update(p.data)
                                    sign()
                                }
                                writePacket(A_AUTH, 2, 0, signature)
                            } else {
                                writePacket(A_AUTH, 3, 0, adbPublicKeyPayload(keyPair.public))
                            }
                        }
                        3 -> writePacket(A_AUTH, 3, 0, adbPublicKeyPayload(keyPair.public))
                    }
                    if (tokenCount > 4) {
                        throw UsbFlashingException("目标机未允许 USB 调试（请解锁屏幕并在弹窗点“允许”）")
                    }
                }
                A_CLSE -> throw UsbFlashingException("ADB 连接被目标机关闭")
            }
        }
        throw UsbFlashingException("ADB 握手超时（请在目标机弹窗点“允许 USB 调试”）")
    }

    fun shell(command: String, timeoutMs: Long = 15000): String {
        val localId = nextLocalId++
        val destination = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
        writePacket(A_OPEN, localId, 0, destination)
        var remoteId = -1
        val output = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        var sawOpen = false
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1000)
            val p = readPacket(minOf(remaining, 10000))
            when (p.command) {
                A_OKAY -> {
                    if (p.arg1 == localId) {
                        remoteId = p.arg0
                        sawOpen = true
                    }
                }
                A_WRTE -> {
                    if (p.arg1 == localId) {
                        if (!sawOpen) {
                            remoteId = p.arg0
                            sawOpen = true
                        }
                        output.write(p.data)
                        if (remoteId >= 0) {
                            writePacket(A_OKAY, localId, remoteId)
                        }
                    }
                }
                A_CLSE -> {
                    if (p.arg1 == localId) {
                        if (remoteId >= 0) {
                            try {
                                writePacket(A_CLSE, localId, remoteId)
                            } catch (_: Throwable) {
                            }
                        }
                        if (!sawOpen) throw UsbFlashingException("目标机拒绝打开 shell")
                        return output.toString(Charsets.UTF_8.name())
                    }
                }
            }
        }
        throw UsbFlashingException("ADB shell 超时")
    }

    fun rebootBootloader() {
        try {
            shell("reboot bootloader", 4000)
        } catch (_: Throwable) {
        }
    }

    override fun close() {
        try {
            connection.releaseInterface(iface)
        } catch (_: Throwable) {
        }
        try {
            connection.close()
        } catch (_: Throwable) {
        }
    }
}
