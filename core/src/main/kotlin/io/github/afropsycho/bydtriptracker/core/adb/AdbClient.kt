// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** The device does not know our key and nobody is asked to accept it. */
class NotAllowed : IOException("the key is not accepted")

/**
 * Just enough of the ADB protocol to run a command on the device the app itself runs on, over its
 * own loopback address. The person has to have switched ADB on and accepted the key once.
 */
class AdbClient private constructor(private val socket: Closeable, input: InputStream, private val output: OutputStream) : Closeable {
    private val input = DataInputStream(input)
    private var nextId = 1

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size).putInt(data.sumOf { it.toInt() and 0xFF }).putInt(command.inv()).put(data)
        output.write(b.array())
        output.flush()
    }

    private fun receive(): Message {
        val h = ByteArray(24)
        input.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val command = b.int
        val arg0 = b.int
        val arg1 = b.int
        val length = b.int
        if (length !in 0..MAX_ANSWER) throw IOException("not ADB")
        val data = ByteArray(length)
        input.readFully(data)
        return Message(command, arg0, arg1, data)
    }

    private fun connect(key: KeyPair, name: String, askPerson: Boolean) {
        send(CNXN, VERSION, MAX_DATA, "host::$name\u0000".toByteArray())
        var signed = false
        var asked = false
        while (true) {
            val m = receive()
            when {
                m.command == CNXN -> return
                m.command != AUTH || m.arg0 != TOKEN -> throw IOException("unexpected answer")
                !signed -> {
                    signed = true
                    send(AUTH, SIGNATURE, 0, sign(key, m.data))
                }
                askPerson && !asked -> {
                    asked = true
                    send(AUTH, PUBLIC_KEY, 0, (Base64.getEncoder().encodeToString(publicKey(key.public as RSAPublicKey)) + " " + name + "\u0000").toByteArray())
                }
                else -> throw NotAllowed()
            }
        }
    }

    /** Runs [command] in the device's shell and returns what it wrote. */
    fun shell(command: String): String {
        val id = nextId++
        send(OPEN, id, 0, "shell:$command\u0000".toByteArray())
        val out = ByteArrayOutputStream()
        var remote = 0
        while (true) {
            val m = receive()
            if (m.arg1 != id) continue
            when (m.command) {
                OKAY -> remote = m.arg0
                WRTE -> {
                    if (out.size() < MAX_ANSWER) out.write(m.data)
                    send(OKAY, id, m.arg0)
                }
                CLSE -> {
                    if (remote != 0) send(CLSE, id, m.arg0)
                    return String(out.toByteArray(), Charsets.UTF_8)
                }
            }
        }
    }

    override fun close() = socket.close()

    companion object {
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val CLSE = 0x45534c43
        private const val WRTE = 0x45545257
        private const val TOKEN = 1
        private const val SIGNATURE = 2
        private const val PUBLIC_KEY = 3
        private const val VERSION = 0x01000000
        private const val MAX_DATA = 4096
        private const val MAX_ANSWER = 1 shl 20

        /** What stands before a SHA-1 value in a PKCS 1 signature. */
        private val SHA1_PREFIX = intArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
            .map { it.toByte() }.toByteArray()

        fun newKey(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

        /** The token is signed as it is, as if it were a SHA-1 value. */
        internal fun sign(key: KeyPair, token: ByteArray): ByteArray = Signature.getInstance("NONEwithRSA").run {
            initSign(key.private)
            update(SHA1_PREFIX + token)
            sign()
        }

        /** The key in the form Android keeps it: numbers in little-endian words, with two helpers for fast arithmetic. */
        internal fun publicKey(k: RSAPublicKey): ByteArray {
            val words = 64
            val n = k.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val b = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(words)
            b.putInt(r32.subtract(n.mod(r32).modInverse(r32)).toInt())
            fun put(v: BigInteger) {
                var x = v
                repeat(words) {
                    b.putInt(x.toInt())
                    x = x.shiftRight(32)
                }
            }
            put(n)
            put(BigInteger.ONE.shiftLeft(words * 32).modPow(BigInteger.valueOf(2), n))
            b.putInt(k.publicExponent.toInt())
            return b.array()
        }

        /**
         * [askPerson]: when the key is new, the device shows its question, and the answer is waited for
         * up to [waitMs]. Throws [NotAllowed] without it.
         */
        fun connect(host: String, port: Int, key: KeyPair, name: String, askPerson: Boolean, waitMs: Int = 60_000): AdbClient {
            val s = Socket()
            try {
                s.connect(InetSocketAddress(host, port), 3_000)
                s.soTimeout = if (askPerson) waitMs else 10_000
                val c = AdbClient(s, s.getInputStream(), s.getOutputStream())
                c.connect(key, name, askPerson)
                s.soTimeout = 30_000
                return c
            } catch (e: Exception) {
                s.close()
                throw if (e is IOException) e else IOException(e)
            }
        }
    }
}
