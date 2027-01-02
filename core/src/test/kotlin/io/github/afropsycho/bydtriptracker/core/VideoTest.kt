// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import io.github.afropsycho.bydtriptracker.core.adb.AdbClient
import io.github.afropsycho.bydtriptracker.core.adb.NotAllowed
import io.github.afropsycho.bydtriptracker.core.video.BrakeDetector
import io.github.afropsycho.bydtriptracker.core.video.CarMoment
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.Duty
import io.github.afropsycho.bydtriptracker.core.video.DutyRule
import io.github.afropsycho.bydtriptracker.core.video.ExportPlan
import io.github.afropsycho.bydtriptracker.core.video.Lens
import io.github.afropsycho.bydtriptracker.core.video.MotionDetector
import io.github.afropsycho.bydtriptracker.core.video.Near
import io.github.afropsycho.bydtriptracker.core.video.PowerGuard
import io.github.afropsycho.bydtriptracker.core.video.Sensitivity
import io.github.afropsycho.bydtriptracker.core.video.ShockDetector
import io.github.afropsycho.bydtriptracker.core.video.VideoGroup
import io.github.afropsycho.bydtriptracker.core.video.VideoQuota
import io.github.afropsycho.bydtriptracker.core.video.VideoSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import kotlin.concurrent.thread

class VideoTest {
    private fun clip(start: Long, end: Long, kind: Clip.Kind = Clip.Kind.DRIVE, boot: Int = 3) =
        Clip(boot, start, end, 1_700_000_000_000 + start, kind, if (kind == Clip.Kind.FLAGGED) Clip.Reason.SHOCK else Clip.Reason.NONE)

    // ---------- files ----------

    @Test
    fun namesCarryEverything() {
        val c = clip(5_000, 65_000, Clip.Kind.FLAGGED)
        assertEquals(c, Clip.parse(c.name))
        for (bad in listOf("", "config.json", "../v_1_2_3_4_d_none.mp4", "v_1_2_3_4_x_none.mp4", "v_1_2_3_4_d_none.mp4.part", "v_1_2_3_4_d_none.mp4/../x")) assertNull(bad, Clip.parse(bad))
    }

    @Test
    fun quotaTakesTheOldestDrivesOnly() {
        val files = (0 until 10).map { clip(it * 60_000L, it * 60_000L + 60_000) to 100L } +
            (clip(0, 30_000, Clip.Kind.FLAGGED) to 5_000L) + (clip(1, 60_000, Clip.Kind.KEPT) to 5_000L)
        assertEquals(emptyList<Clip>(), VideoQuota.toDelete(files, 1_000))
        assertEquals(listOf(0L, 60_000L, 120_000L), VideoQuota.toDelete(files.shuffled(java.util.Random(1)), 750).map { it.startUp })
        assertEquals(10, VideoQuota.toDelete(files, 0).size)
    }

    @Test
    fun slicesAreShownAsHalfHours() {
        val all = (0 until 40).map { clip(it * 60_000L, it * 60_000L + 60_000) } + clip(9_000_000, 9_060_000) + clip(100, 30_100, Clip.Kind.FLAGGED)
        val g = VideoGroup.of(all.shuffled(java.util.Random(2)))
        assertEquals(listOf(1, 10, 1, 30), g.map { it.clips.size })
        assertEquals(30 * 60_000L, g.last().durationMs)
        // Another start of the head unit never joins.
        assertEquals(2, VideoGroup.of(listOf(clip(0, 60_000), clip(60_000, 120_000, boot = 4))).size)
    }

    // ---------- video and route ----------

    private fun fixes(n: Int, t0: Long, up0: Long?, boot: Int) = List(n) { i ->
        Fix(
            tMs = t0 + i * 1000L, lat = 40.0 + i * 1e-4, lon = 30.0, speedKmh = 40.0, distM = i * 11.0, altM = null, headingDeg = null, accuracyM = null,
            upMs = up0?.plus(i * 1000L), boot = if (up0 == null) null else boot,
        )
    }

    @Test
    fun videoFollowsTheRouteThroughGapsAndStops() {
        // Two parts with an hour between them; the clock of the head unit began anew in between.
        val t = Timeline(listOf(fixes(100, 1_000_000, 50_000, 3), fixes(50, 5_000_000, 7_000, 4)))
        val s = VideoSync(t, listOf(clip(40_000, 100_000), clip(120_000, 300_000), clip(20_000, 60_000, boot = 4), clip(0, 999_999, boot = 9)))
        // Uptime 50..99 s, then a hole, then 120..149 s; in the second part 20..56 s.
        assertEquals(listOf(0..49, 70..99, 113..149), s.covered)
        assertEquals(3, s.used.size)
        val a = s.at(10_500.0)!!
        assertEquals(40_000L, a.clip.startUp)
        assertEquals(20_500L, a.offsetMs)
        assertNull(s.at(60_000.0))
        assertEquals(20_000L, s.at(t.axisMs[120].toDouble() + 400)!!.clip.startUp)
        assertEquals(7_400L, s.at(t.axisMs[120].toDouble() + 400)!!.offsetMs)
    }

    @Test
    fun exportTakesTheRightBitsOfTheFiles() {
        // 100 s of driving, 11 m a second, from 50 s on the uptime clock. Files with a hole from 90 to 100 s.
        val t = Timeline(listOf(fixes(101, 1_000_000, 50_000, 3)))
        val s = VideoSync(t, listOf(clip(40_000, 70_000), clip(70_000, 90_000), clip(100_000, 160_000)))
        val p = ExportPlan.of(t, s, 10_000, 90_000, false)
        assertEquals(3, p.pieces.size)
        assertEquals(20_000L, p.pieces[0].fromMs)
        assertEquals(10_000L, p.pieces[0].axisMs)
        assertEquals(70_000.0, p.lengthMs.toDouble(), 700.0)
        assertEquals(0L to 50_000L, p.pieces[2].let { it.fromMs to it.axisMs })
        assertEquals(40_000L, p.pieces[2].toMs)
        // Without the ends: 300 m are 28 s.
        val hidden = ExportPlan.of(t, s, 0, 100_000, true)
        assertEquals(28_000L to 72_000L, hidden.fromAxis to hidden.toAxis)
        assertEquals(28_000L, hidden.pieces.first().axisMs)
        assertTrue(ExportPlan.of(t, s, 0, 20_000, true).pieces.isEmpty())
        assertTrue(ExportPlan.of(t, VideoSync(t, emptyList()), 0, 100_000, false).pieces.isEmpty())
    }

    @Test
    fun aVideoKnowsItsPlaceOnTheTrip() {
        val t = Timeline(listOf(fixes(100, 1_000_000, 50_000, 3), fixes(50, 5_000_000, 7_000, 4)))
        val c = clip(40_000, 100_000)
        val s = VideoSync(t, listOf(c))
        val offset = s.at(30_500.0)!!.offsetMs
        assertEquals(30_500.0, VideoSync.axisOf(t, c, offset)!!, 1.0)
        // Before the trip began, and under another start of the head unit.
        assertNull(VideoSync.axisOf(t, c, 0))
        assertNull(VideoSync.axisOf(t, clip(40_000, 100_000, boot = 9), 20_000))
    }

    @Test
    fun onlyTheSameNetworkCounts() {
        fun ip(s: String) = InetAddress.getByName(s).address
        assertTrue(Near.same(ip("192.168.43.1"), ip("192.168.43.77"), 24))
        assertFalse(Near.same(ip("192.168.43.1"), ip("192.168.44.1"), 24))
        assertTrue(Near.same(ip("10.0.0.1"), ip("10.0.3.9"), 22))
        assertFalse(Near.same(ip("10.0.0.1"), ip("10.0.4.9"), 22))
        assertFalse(Near.same(ip("10.0.0.1"), ip("fe80::1"), 8))
        assertFalse(Near.same(ip("10.0.0.1"), ip("10.0.0.2"), 0))
    }

    // ---------- dashcam or sentry ----------

    private class Car(hours: Int = 4) {
        val ended = ArrayList<PowerGuard.Stop>()
        val rule = DutyRule({ hours })
        var now = Duty.NONE
        var t = 0L

        /** [s] seconds in this state; what is done at the end of it. */
        fun run(s: Int, gear: Char?, on: Boolean?, volts: Double? = 13.2, kmh: Double = 0.0, pct: Double = 60.0, dashcam: Boolean = true, sentry: Boolean = true): Duty {
            repeat(s) {
                t += 1000
                now = rule.next(CarMoment(t, gear != null, gear == 'P', gear == 'N', kmh, on, on?.not(), volts, pct), dashcam, sentry, now) { ended.add(it) }
            }
            return now
        }
    }

    @Test
    fun dashcamFromDriveToParkAndSentryAfter() {
        val c = Car()
        assertEquals(Duty.SENTRY, c.run(5, 'P', true))
        assertTrue(c.rule.manned)
        assertEquals(Duty.DRIVE, c.run(1, 'D', true))
        assertEquals(Duty.DRIVE, c.run(900, 'D', true))
        assertEquals(Duty.DRIVE, c.run(60, 'N', true))
        assertEquals(Duty.DRIVE, c.run(5, 'R', true))
        assertEquals(Duty.SENTRY, c.run(1, 'P', true))
        // Through switching off without a break, and the guard only after half a minute.
        for (i in 1..120) assertEquals("second $i", Duty.SENTRY, c.run(1, 'P', false))
        assertFalse(c.rule.manned)
        assertEquals(c.t - 89_000 + 4 * 3_600_000L, c.rule.sentryUntilUp)
        assertEquals(Duty.DRIVE, c.run(2, 'D', true))
        assertEquals(0L, c.rule.sentryUntilUp)
    }

    @Test
    fun eachOfTheTwoWorksAlone() {
        val c = Car()
        assertEquals(Duty.NONE, c.run(5, 'D', true, dashcam = false))
        assertEquals(Duty.SENTRY, c.run(5, 'P', true, dashcam = false))
        val d = Car()
        assertEquals(Duty.DRIVE, d.run(5, 'D', true, sentry = false))
        assertEquals(Duty.NONE, d.run(5, 'P', true, sentry = false))
        assertEquals(Duty.NONE, d.run(100, 'P', false, sentry = false))
    }

    @Test
    fun sentryEndsForTheBatteryAndBeginsAgainWithTheCar() {
        val c = Car()
        c.run(5, 'P', true)
        assertEquals(Duty.SENTRY, c.run(300, 'P', false))
        assertEquals(Duty.NONE, c.run(1_800, 'P', false, volts = 11.5))
        assertEquals(listOf(PowerGuard.Stop.LOW_12V), c.ended)
        assertEquals("LOW_12V", c.rule.stopped)
        assertEquals(Duty.NONE, c.run(60, 'P', false, volts = 13.0))
        assertEquals(Duty.SENTRY, c.run(1, 'P', true))
        assertEquals("", c.rule.stopped)
        val t = Car(hours = 1)
        t.run(5, 'P', true)
        t.run(3_700, 'P', false)
        assertEquals(listOf(PowerGuard.Stop.TIME), t.ended)
    }

    @Test
    fun withoutAGearTheSpeedTells() {
        val c = Car()
        assertEquals(Duty.NONE, c.run(5, null, null))
        assertEquals(Duty.DRIVE, c.run(5, null, null, kmh = 30.0))
        assertEquals(Duty.DRIVE, c.run(200, null, null))
        assertEquals(Duty.NONE, c.run(200, null, null))
    }

    @Test
    fun oldTripsHaveNoVideo() {
        val s = VideoSync(Timeline(listOf(fixes(50, 1_000_000, null, 0))), listOf(clip(0, 999_999, boot = 0)))
        assertTrue(s.isEmpty)
        assertNull(s.at(1_000.0))
        assertTrue(VideoSync(Timeline(emptyList()), emptyList()).isEmpty)
    }

    // ---------- noticing ----------

    private val w = 160
    private val h = 120

    private fun picture(light: Int, noise: java.util.Random, box: IntArray? = null) = ByteArray(w * h) { i ->
        val x = i % w
        val y = i / w
        var v = 90 + light + (x * 7 + y * 3) % 40 + noise.nextInt(7) - 3
        if (box != null && x in box[0] until box[0] + 12 && y in box[1] until box[1] + 30) v += 70
        v.coerceIn(0, 255).toByte()
    }

    @Test
    fun motionInTheCarParkCountsTowardsTheQuotaUnlessKept() {
        fun seen(start: Long, r: Clip.Reason) = Clip(3, start, start + 30_000, 1_700_000_000_000 + start, Clip.Kind.FLAGGED, r)
        val motion = seen(0, Clip.Reason.MOTION)
        val knock = seen(60_000, Clip.Reason.KNOCK)
        val all = listOf(motion, knock, clip(120_000, 180_000))
        assertEquals(knock, Clip.parse(knock.name))
        assertEquals(listOf(motion), VideoQuota.toDelete(all.map { it to 5_000L }, 5_000))
        val kept = motion.kept(true)!!
        assertTrue(kept.sentry && !kept.passing && kept.coverMs == motion.coverMs)
        assertEquals(motion, kept.kept(false))
        assertNull(knock.kept(true))
        // Kept or not, they never join a drive.
        assertEquals(3, VideoGroup.of(listOf(kept, knock, clip(30_000, 90_000).kept(true)!!)).size)
    }

    @Test
    fun motionIsAPersonAndNotTheLight() {
        val r = java.util.Random(4)
        for (s in Sensitivity.values()) {
            val m = MotionDetector(w, h)
            repeat(60) { assertEquals(-1, m.look(picture(0, r), s)) }
            // A cloud: all of it gets brighter.
            repeat(30) { assertEquals(-1, m.look(picture(it * 2, r), s)) }
            repeat(60) { m.look(picture(60, r), s) }
            // Somebody walks through the bottom right view.
            val seen = (0 until 12).map { m.look(picture(60, r, intArrayOf(84 + it * 5, 75)), s) }
            assertTrue("$s $seen", 3 in seen)
            assertFalse(0 in seen || 1 in seen || 2 in seen)
        }
    }

    @Test
    fun aKnockIsNotTheWind() {
        val d = ShockDetector()
        val r = java.util.Random(5)
        var most = 0.0
        repeat(500) { most = maxOf(most, d.jolt(0.05f * r.nextFloat(), 0.05f * r.nextFloat(), 9.81f + 0.05f * r.nextFloat())) }
        assertTrue(most < ShockDetector.parkedLimit(Sensitivity.HIGH))
        assertTrue(d.jolt(2.5f, 0f, 9.8f) > ShockDetector.parkedLimit(Sensitivity.MEDIUM))
        assertTrue(ShockDetector.parkedLimit(Sensitivity.LOW) > ShockDetector.parkedLimit(Sensitivity.HIGH))
    }

    @Test
    fun onlyHardBrakingCounts() {
        fun drive(dropPerStep: Double): Int {
            val b = BrakeDetector()
            var v = 90.0
            var n = 0
            for (i in 0 until 40) {
                if (i > 10) v = maxOf(0.0, v - dropPerStep)
                if (b.update(i * 500L, v, null) != null) n++
            }
            return n
        }
        assertEquals(0, drive(4.0)) // 2.2 m/s²
        assertEquals(1, drive(13.0)) // 7.2 m/s², once although it lasts
    }

    @Test
    fun theBatteriesComeFirst() {
        assertFalse(PowerGuard.mayStart(null, 80.0))
        assertFalse(PowerGuard.mayStart(12.7, 80.0))
        assertFalse(PowerGuard.mayStart(13.3, 15.0))
        assertTrue(PowerGuard.mayStart(13.3, null))
        val g = PowerGuard(0, 4 * 3_600_000L)
        assertEquals(PowerGuard.Stop.NONE, g.check(1_000, 13.2, 60.0))
        // A short dip, as when something switches on.
        assertEquals(PowerGuard.Stop.NONE, g.check(2_000, 12.5, 60.0))
        assertEquals(PowerGuard.Stop.NONE, g.check(50_000, 12.5, 60.0))
        assertEquals(PowerGuard.Stop.NONE, g.check(55_000, 13.0, 60.0))
        assertEquals(PowerGuard.Stop.NONE, g.check(60_000, 12.7, 60.0))
        assertEquals(PowerGuard.Stop.LOW_12V, g.check(120_000, 12.7, 60.0))
        assertEquals(PowerGuard.Stop.LOW_BATTERY, PowerGuard(0, 1_000_000).check(1, 13.2, 15.0))
        val blind = PowerGuard(0, 1_000_000)
        assertEquals(PowerGuard.Stop.NONE, blind.check(1_000, null, 60.0))
        assertEquals(PowerGuard.Stop.UNREADABLE, blind.check(61_000, null, 60.0))
        assertEquals(PowerGuard.Stop.TIME, PowerGuard(0, 3_600_000).check(3_600_000, 13.2, 60.0))
    }

    // ---------- the car's own numbers ----------

    @Test
    fun strangeNumbersAreNoNumbers() {
        assertNull(VehicleDecode.rpm(8191.0))
        assertEquals(1_200.0, VehicleDecode.rpm(1_200.0)!!, 0.0)
        assertEquals(13.7, VehicleDecode.volts(13.7)!!, 1e-9)
        assertEquals(13.7, VehicleDecode.volts(137.0)!!, 1e-9)
        assertEquals(13.7, VehicleDecode.volts(13_700.0)!!, 1e-9)
        assertNull(VehicleDecode.volts(0.0))
        assertEquals(250.0, CarInfoDecode.tyreKpa(2.5)!!, 1e-9)
        assertEquals(248.0, CarInfoDecode.tyreKpa(36.0)!!, 1.0)
        assertEquals(250.0, CarInfoDecode.tyreKpa(250.0)!!, 1e-9)
        for (bad in listOf(0.0, -1.0, 255_000.0, 65_535.0)) assertNull(CarInfoDecode.tyreKpa(bad))
        assertNull(CarInfoDecode.rate(102.3))
        assertEquals(95, CarInfoDecode.minutes(doubleArrayOf(1.0, 35.0)))
        assertNull(CarInfoDecode.minutes(doubleArrayOf(255.0, 255.0)))
        assertNull(CarInfoDecode.minutes(null))
        assertEquals(true, CarInfoDecode.locked(2.0))
        assertNull(CarInfoDecode.locked(-1.0))
        assertEquals(emptyList<Int>(), CarInfoDecode.radar(doubleArrayOf(150.0, 150.0, 255.0)))
    }

    @Test
    fun aWheelThatLosesAirStandsOut() {
        fun info(vararg kpa: Double?) = CarInfo(tyres = kpa.toList())
        assertEquals(emptyList<Int>(), Tyres.suspicious(info(250.0, 245.0, 270.0, 265.0)))
        assertEquals(listOf(1), Tyres.suspicious(info(250.0, 215.0, 270.0, 265.0)))
        assertEquals(listOf(2), Tyres.suspicious(info(null, null, 180.0, null)))
        assertEquals(listOf(0), Tyres.suspicious(CarInfo(tyreAlarm = listOf(true, false, false, false))))
        assertEquals(emptyList<Int>(), Tyres.suspicious(CarInfo()))
    }

    @Test
    fun aLowSmallBatteryIsToldOnlyWithTheCarOn() {
        val v = VoltWatch()
        assertFalse(v.low(0, 12.1, true))
        assertTrue(v.low(61_000, 12.1, true))
        assertFalse(v.low(62_000, 13.5, true))
        assertFalse(v.low(200_000, 12.1, false))
    }

    // ---------- ADB, against a small copy of the device's side ----------

    private class Device(private val knows: Boolean, private val accepts: Boolean) {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val commands = ArrayList<String>()
        var signature: ByteArray? = null
        var key: String? = null
        val token = ByteArray(20) { (it * 11).toByte() }

        fun run() = thread(isDaemon = true) {
            server.accept().use { s ->
                val input = DataInputStream(s.getInputStream())
                fun send(name: String, a: Int, b: Int, data: ByteArray = ByteArray(0)) {
                    val c = ByteBuffer.wrap(name.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).int
                    s.getOutputStream().write(
                        ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN).putInt(c).putInt(a).putInt(b).putInt(data.size)
                            .putInt(data.sumOf { it.toInt() and 0xFF }).putInt(c.inv()).put(data).array(),
                    )
                }
                try {
                    while (true) {
                        val head = ByteArray(24)
                        input.readFully(head)
                        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                        val name = String(head, 0, 4)
                        val a0 = b.getInt(4)
                        val data = ByteArray(b.getInt(12))
                        input.readFully(data)
                        when (name) {
                            "CNXN" -> send("AUTH", 1, 0, token)
                            "AUTH" -> if (a0 == 2) {
                                signature = data
                                if (knows) send("CNXN", 0x01000000, 4096, "device::".toByteArray()) else send("AUTH", 1, 0, token)
                            } else {
                                key = String(data).trimEnd('\u0000')
                                if (accepts) send("CNXN", 0x01000000, 4096, "device::".toByteArray()) else s.close()
                            }
                            "OPEN" -> {
                                commands.add(String(data).trimEnd('\u0000'))
                                send("OKAY", 7, a0)
                                send("WRTE", 7, a0, "mer".toByteArray())
                                send("WRTE", 7, a0, "haba\n".toByteArray())
                                send("CLSE", 7, a0)
                            }
                        }
                    }
                } catch (_: java.io.IOException) {
                }
            }
        }
    }

    private val key: KeyPair by lazy { AdbClient.newKey() }

    private fun connect(d: Device, ask: Boolean) = AdbClient.connect("127.0.0.1", d.server.localPort, key, "test", ask, 3_000)

    @Test
    fun adbRunsACommandWithAKnownKey() {
        val d = Device(knows = true, accepts = false).also { it.run() }
        connect(d, false).use {
            assertEquals("merhaba\n", it.shell("echo 1"))
            assertEquals("merhaba\n", it.shell("echo 2"))
        }
        assertEquals(listOf("shell:echo 1", "shell:echo 2"), d.commands)
        // The signature is that of a SHA-1 value, the token itself.
        val plain = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.DECRYPT_MODE, key.public)
            doFinal(d.signature)
        }
        assertEquals(d.token.toList(), plain.takeLast(20))
        assertEquals(35, plain.size)
    }

    @Test
    fun adbAsksThePersonOnlyWhenTold() {
        val quiet = Device(knows = false, accepts = true).also { it.run() }
        try {
            connect(quiet, false).close()
            fail()
        } catch (_: NotAllowed) {
        }
        assertNull(quiet.key)
        val d = Device(knows = false, accepts = true).also { it.run() }
        connect(d, true).use { assertEquals("merhaba\n", it.shell("id")) }
        val sent = d.key
        assertNotNull(sent)
        // Android's own form: word count, a helper, the modulus, another helper, the exponent.
        val raw = ByteBuffer.wrap(Base64.getDecoder().decode(sent!!.substringBefore(' '))).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(524, raw.capacity())
        assertEquals(64, raw.getInt(0))
        val n = (key.public as RSAPublicKey).modulus
        assertEquals(n.toInt(), raw.getInt(8))
        assertEquals(-1, raw.getInt(4) * n.toInt())
        assertEquals(65537, raw.getInt(520))
        val no = Device(knows = false, accepts = false).also { it.run() }
        try {
            connect(no, true).close()
            fail()
        } catch (_: java.io.IOException) {
        }
    }

    @Test
    fun coversShowWhatHappened() {
        fun clip(ms: Long, k: Clip.Kind, r: Clip.Reason) = Clip(1, 1_000, 1_000 + ms, 0, k, r)
        assertEquals(15_000, clip(90_000, Clip.Kind.FLAGGED, Clip.Reason.MOTION).coverMs)
        // Flagged 4 s after the engine had begun.
        assertEquals(4_000, clip(19_000, Clip.Kind.FLAGGED, Clip.Reason.MOTION).coverMs)
        assertEquals(0, clip(9_000, Clip.Kind.FLAGGED, Clip.Reason.BRAKE).coverMs)
        assertEquals(1_000, clip(2_000, Clip.Kind.DRIVE, Clip.Reason.NONE).coverMs)
        assertTrue(clip(90_000, Clip.Kind.FLAGGED, Clip.Reason.MOTION).sentry)
        assertFalse(clip(90_000, Clip.Kind.FLAGGED, Clip.Reason.BRAKE).sentry)
        assertFalse(clip(60_000, Clip.Kind.DRIVE, Clip.Reason.NONE).sentry)
    }

    @Test
    fun lensBendsOutwardsAndEvenly() {
        assertEquals(0.0, Lens.source(0.0, 0.0).first, 1e-9)
        var last = 0.0
        for (i in 1..20) {
            val (x, y) = Lens.source(i / 20.0, 0.0)
            assertEquals(0.0, y, 1e-9)
            assertTrue(x > last)
            last = x
            val (mx, _) = Lens.source(-i / 20.0, 0.0)
            assertEquals(-x, mx, 1e-9)
        }
        // The flat picture is filled up to its sides.
        assertTrue(last <= 1.0)
        val w = 160
        val h = 120
        val m = Lens.map(w, h)
        // Every point comes out of its own camera's quarter.
        for (i in m.indices) if (m[i] >= 0) assertEquals((i % w >= 80) to (i / w >= 60), (m[i] % w >= 80) to (m[i] / w >= 60))
        assertTrue(m.count { it >= 0 } > m.size * 0.97)
    }
}
