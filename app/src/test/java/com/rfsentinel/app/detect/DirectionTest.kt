package com.rfsentinel.app.detect

import com.rfsentinel.app.detect.Direction.Heard
import com.rfsentinel.app.detect.Direction.Where
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Random
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** [Direction] from fixes and readings to what is shown and said. The drive goes north from a made-up place. */
class DirectionTest {
    private val mac = "02:00:00:AA:BB:01"
    private var now = 1_700_000_000_000L
    private var y = 0.0

    @Before fun setUp() { Direction.reset(); Direction.enabled = true; Direction.frontRear = false }
    @After fun tearDown() { Direction.reset(); Direction.enabled = true; Direction.frontRear = false }

    private fun second(speed: Double, readings: () -> Unit = {}): List<String> {
        now += 1_000; y += speed
        Direction.fix(now - 300, 10.0 + (y - 0.3 * speed) / 110_540.0, 20.0, speed, if (speed > 1) 0.0 else null, 5.0)
        readings()
        return Direction.tick(now)
    }

    private fun hear(r: Random, address: String, along: Double, across: Double, n: Int = 6) {
        val d = max(hypot(along, across), 7.0); val x = -74 - 21 * log10(d / 100) + 2 * along / d
        if (x > -89) repeat(n) { Direction.sample(address.lowercase(), max(x + 2.5 * r.nextGaussian(), -86.0).roundToInt(), now, null, null) }
    }

    private fun follow(address: String = mac, heard: Heard = Heard.USB, strong: Boolean = true, wearable: Boolean = false, fixed: Boolean = false, rssi: Int = -85) =
        Direction.follow(address, "Sierra Wireless AirLink", heard, strong, wearable, fixed, if (heard == Heard.USB) 157 else 0, rssi, now)

    @Test fun aheadThenBehindYou() {
        val r = Random(1); repeat(3) { second(27.0) }
        val at = y + 600; follow()
        val seen = ArrayList<Pair<Double, Direction.Read?>>()
        repeat(38) { second(27.0) { hear(r, mac, at - y, 10.0) }; seen += (at - y) to Direction.read(mac, now) }
        val before = seen.filter { it.first in 30.0..250.0 }.mapNotNull { it.second }
        assertTrue(before.isNotEmpty() && before.all { it.where == Where.AHEAD })
        val after = seen.first { it.first < -110 }.second
        assertEquals(Where.BEHIND, after?.where)
        assertEquals("Behind you", after?.text)
        assertEquals("▼ BEHIND", after?.badge)
        assertEquals(180, after?.lean)
    }

    @Test fun nothingWithoutGpsOrWhenOff() {
        follow(); repeat(5) { now += 1_000; Direction.sample(mac.lowercase(), -70, now, null, null); Direction.tick(now) }
        assertNull(Direction.read(mac, now))
        assertFalse(Direction.workingOn(mac, now))
        repeat(3) { second(27.0) { Direction.sample(mac.lowercase(), -70, now, null, null) } }
        assertTrue(Direction.read(mac, now) != null || Direction.workingOn(mac, now))
        Direction.enabled = false
        assertNull(Direction.read(mac, now)); assertFalse(Direction.active(now))
    }

    @Test fun bluetoothOnlyAtDrivingSpeed() {
        repeat(3) { second(4.0) }
        follow(heard = Heard.BLUETOOTH, wearable = true, rssi = -80)
        assertFalse(Direction.follows(mac, Heard.BLUETOOTH))
        repeat(3) { second(20.0) }
        follow(heard = Heard.BLUETOOTH, wearable = true, rssi = -80)
        assertTrue(Direction.follows(mac, Heard.BLUETOOTH))
        repeat(6) { second(20.0) { Direction.reading(mac, -80, Heard.BLUETOOTH, now, now) } }
        // Slowed down: nothing shown, and after a while it is no longer followed at all.
        second(3.0) { Direction.reading(mac, -60, Heard.BLUETOOTH, now, now) }
        assertNull(Direction.read(mac, now))
        repeat(12) { second(3.0) { Direction.reading(mac, -60, Heard.BLUETOOTH, now, now) } }
        assertFalse(Direction.follows(mac, Heard.BLUETOOTH))
    }

    @Test fun carGearStaysFollowedAtALight() {
        repeat(3) { second(15.0) }; follow()
        repeat(20) { second(0.0) { Direction.sample(mac.lowercase(), -75, now, null, null) } }
        assertTrue(Direction.follows(mac, Heard.USB))
    }

    @Test fun withYouIsShownAndSaidOnce() {
        val r = Random(7); repeat(3) { second(27.0) }; follow(rssi = -72)
        val said = ArrayList<String>()
        repeat(110) {
            second(27.0) { hear(r, mac, -45.0 + 8 * r.nextGaussian(), 3.0) }
            Direction.callout(now)?.let { said += it.read.text }
        }
        assertEquals(Where.WITH, Direction.read(mac, now)?.where)
        assertTrue(said.toString(), said.count { it.startsWith("Moving with you") } == 1)
    }

    @Test fun oneYouPassedThatFollowsIsWithYouBehind() {
        // Parked 500 m up the road; pulls out 4 s after you pass, catches up and settles 70 m behind.
        var with = 0; var behind = 0; var ahead = 0
        for (seed in 1L..8L) {
            Direction.reset(); val r = Random(seed); repeat(3) { second(27.0) }
            val address = "02:00:00:AA:CC:%02X".format(seed); val at = y + 500; follow(address); var other = at; var v = 0.0
            repeat(140) {
                second(27.0) {
                    if (y > at + 100) { v = if (y - other <= 70) 27.0 else minOf(v + 3, 35.0); other += v }
                    hear(r, address, other - y, 5.0)
                }
            }
            val d = Direction.read(address, now)
            if (d?.where == Where.WITH) with++
            if (d?.side == Where.BEHIND) behind++ else if (d?.side == Where.AHEAD) ahead++
        }
        assertTrue("with you in $with of 8", with >= 7)
        assertTrue("behind in $behind, ahead in $ahead of 8", behind >= 4 && ahead <= 1)
    }

    @Test fun firstHeardAfterALongQuietTime() {
        // Parked with no new fixes for a minute: the first hit must not be thrown away as if you had come out of a tunnel.
        repeat(5) { second(10.0) }
        now += 60_000; follow(); Direction.tick(now)
        assertTrue(Direction.follows(mac, Heard.USB)); assertTrue(Direction.active(now))
        repeat(4) { second(15.0) { Direction.sample(mac.lowercase(), -80, now, null, null) } }
        assertNotNull(Direction.read(mac, now))
    }

    @Test fun aPlateCameraNeverMovesWithYou() {
        val r = Random(7); repeat(3) { second(27.0) }; follow(fixed = true, rssi = -72)
        repeat(110) { second(27.0) { hear(r, mac, -45.0, 3.0) }; assertTrue(Direction.read(mac, now)?.where != Where.WITH) }
    }

    @Test fun oneRouterWithTwoAddressesIsSaidOnce() {
        val twin = "02:00:00:AA:BB:02"; val r = Random(3); repeat(3) { second(27.0) }
        val at = y + 500; follow(); follow(twin); val said = ArrayList<String>()
        repeat(34) {
            second(27.0) { hear(r, mac, at - y, 10.0); hear(r, twin, at - y, 10.0) }
            Direction.callout(now) { a, b -> a.dropLast(1) == b.dropLast(1) }?.let { said += it.read.text }
        }
        assertEquals(said.toString(), 1, said.count { it == "Behind you" })
    }

    @Test fun onlyFollowedAddressesAreTaken() {
        repeat(3) { second(27.0) }
        Direction.sample("02:00:00:00:00:99", -50, now, null, null)
        Direction.reading("02:00:00:00:00:99", -50, Heard.PHONE_WIFI, now, now)
        assertFalse(Direction.active(now)); assertNull(Direction.read("02:00:00:00:00:99", now))
        follow(); assertTrue(Direction.active(now))
        // Old results of a scan say where it was, not where it is.
        follow("02:00:00:00:00:98", Heard.PHONE_WIFI)
        val t = now; now += 6_000; Direction.reading("02:00:00:00:00:98", -50, Heard.PHONE_WIFI, t + 500, now)
        assertTrue(second(27.0).none { it.contains("-50 dBm") })
    }

    @Test fun aStrongHitTakesAWeakOnesPlace() {
        repeat(3) { second(27.0) }
        for (i in 1..12) follow("02:00:00:00:01:%02X".format(i), strong = false)
        follow("02:00:00:00:02:01", strong = false)
        assertFalse(Direction.follows("02:00:00:00:02:01", Heard.USB))
        follow("02:00:00:00:02:02", strong = true)
        assertTrue(Direction.follows("02:00:00:00:02:02", Heard.USB))
        assertEquals(11, (1..12).count { Direction.follows("02:00:00:00:01:%02X".format(it), Heard.USB) })
    }

    @Test fun theClockSetBackDoesNotStopIt() {
        repeat(3) { second(27.0) }; follow(); repeat(3) { second(27.0) { Direction.sample(mac.lowercase(), -80, now, null, null) } }
        now -= 3_600_000
        repeat(2) { second(27.0) }; follow()
        assertEquals(1, second(27.0) { Direction.sample(mac.lowercase(), -80, now, null, null) }.size)
    }

    @Test fun aLongBreakStartsOver() {
        repeat(3) { second(27.0) }; follow()
        repeat(4) { second(27.0) { Direction.sample(mac.lowercase(), -80, now, null, null) } }
        now += 30_000; second(27.0)
        assertFalse(Direction.follows(mac, Heard.USB))
    }

    @Test fun theAdaptersFramesArriveByThemselves() {
        // Beacons from the followed router and from another one, as the driver hands them over (each antenna's level too).
        fun beacon(last: Int): ByteArray {
            val h = ByteArray(24); h[0] = 0x80.toByte(); for (i in 4..9) h[i] = 0xFF.toByte()
            for (at in listOf(10, 16)) byteArrayOf(0x02, 0, 0, 0xAA.toByte(), 0xBB.toByte(), last.toByte()).copyInto(h, at)
            return h + ByteArray(12) + byteArrayOf(0, 3, 'c'.code.toByte(), 'a'.code.toByte(), 'r'.code.toByte(), 3, 1, 157.toByte())
        }
        val frames = com.rfsentinel.app.usb.MonitorFrames()
        repeat(3) { second(27.0) }; follow()
        val lines = second(27.0) {
            repeat(5) { val b = beacon(1); frames.frame(b, 0, b.size, 157, -70, now, pathA = -70, pathB = -78) }
            repeat(9) { val b = beacon(2); frames.frame(b, 0, b.size, 157, -40, now, pathA = -40, pathB = -45) }
        }
        // The first reading (from follow, -85) and the five frames, not the other router's.
        assertTrue(lines.toString(), lines.single().contains("-71 dBm x6"))
    }

    @Test fun logLinesNameNoAddress() {
        repeat(3) { second(27.0) }; follow()
        val lines = second(27.0) { Direction.sample(mac.lowercase(), -80, now, null, null) }
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("direction: Sierra Wireless AirLink (USB): "))
        assertFalse(lines[0].contains("AA:BB", ignoreCase = true))
    }

    @Test fun policeTypeHitsOnly() {
        fun hit(c: Category, conf: Int = 60) = Hit(c, "x", conf, "", "")
        assertNotNull(Direction.wants(listOf(hit(Category.PUBLIC_SAFETY))))
        assertNotNull(Direction.wants(listOf(hit(Category.BODY_CAM))))
        assertNotNull(Direction.wants(listOf(hit(Category.ALPR))))
        assertNull(Direction.wants(listOf(hit(Category.CUSTOM), hit(Category.TRACKER), hit(Category.GLASSES))))
        assertNull(Direction.wants(listOf(hit(Category.PUBLIC_SAFETY, 5))))
    }
}
