package com.rfsentinel.app.detect

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Ahead, behind or moving with you (Settings › USB WiFi: direction of police hits): follows every police-type hit you drive
 * past - in-car WiFi, vehicle routers (AirLink, Cradlepoint...), Axon Bluetooth - with one [AheadBehind] each, fed with its
 * readings as they come and with your GPS track, and keeps what to show ([read]).
 *
 * Which hits: the scan service calls [follow] for each one it hears. Readings: raw frames from the USB WiFi adapter
 * ([sample], on the driver's thread) and what the phone's own WiFi and Bluetooth heard ([reading]). Your position: every
 * fix ([fix]). [tick] runs once a second. Thread-safe; no Android here, so it is unit-tested as it is.
 *
 * Bluetooth is worn as well as built into cars: it is only followed while you drive ([WEARABLE_MIN_MS] or faster), and only
 * ever as these three words, never a place or a distance.
 */
object Direction {
    /** Settings › USB WiFi: direction of police hits. */
    @Volatile var enabled = true
    /** Settings › USB WiFi: the adapter's two antennas point ahead (path A) and back (path B). */
    @Volatile var frontRear = false

    enum class Where { AHEAD, BEHIND, WITH }
    /** The radio that hears it: each has its own idea of loud and weak, so each gets its own track. */
    enum class Heard { USB, PHONE_WIFI, BLUETOOTH, USB_BLUETOOTH }

    /**
     * What to show. [likely]: leaning that way, not sure yet. [side]: for one moving with you that you passed or that passed
     * you before, whether it is ahead of or behind you now; else null, one antenna can't tell. [since]: when it became so.
     */
    class Read(val where: Where, val likely: Boolean, val side: Where?, val since: Long, val odds: AheadBehind.Odds) {
        /** "Ahead", "Likely behind you", "Moving with you, behind". */
        val text: String get() = when (where) {
            Where.AHEAD -> if (likely) "Likely ahead" else "Ahead"
            Where.BEHIND -> if (likely) "Likely behind you" else "Behind you"
            Where.WITH -> (if (likely) "Likely moving with you" else "Moving with you") +
                when (side) { Where.AHEAD -> ", ahead"; Where.BEHIND -> ", behind"; else -> "" }
        }
        val arrow: String get() = when (where) { Where.AHEAD -> "▲"; Where.BEHIND -> "▼"; Where.WITH -> "◆" }
        /** "▲ Likely ahead": one line on a card, a list row, the car's screen. */
        val line: String get() = "$arrow $text"
        /** For a small box on a list row: "▲ AHEAD", "▼ BEHIND?" while not sure, "◆ WITH YOU ▼". */
        val badge: String get() = arrow + " " + when (where) { Where.AHEAD -> "AHEAD"; Where.BEHIND -> "BEHIND"; Where.WITH -> "WITH YOU" } +
            (if (likely) "?" else "") + when (side) { Where.AHEAD -> " ▲"; Where.BEHIND -> " ▼"; else -> "" }
        /** On a dark card, and as a box under white text. */
        val colorArgb: Int get() = when (where) {
            Where.AHEAD -> 0xFFFFB74D.toInt(); Where.BEHIND -> 0xFFB0BEC5.toInt(); Where.WITH -> 0xFFFF7B72.toInt()
        }
        val boxArgb: Int get() = when (where) {
            Where.AHEAD -> 0xFFA85B00.toInt(); Where.BEHIND -> 0xFF546E7A.toInt(); Where.WITH -> 0xFFB3261E.toInt()
        }
        /** Where it goes on a radar with the way you drive at the top: degrees clockwise; null when it is with you on no clear side. */
        val lean: Int? get() = when (if (where == Where.WITH) side else where) { Where.AHEAD -> 0; Where.BEHIND -> 180; else -> null }
    }

    // Showing: a state appears at IN and goes under OUT, so it doesn't flicker; under SURE it says "likely".
    private const val IN = 0.72
    private const val OUT = 0.6
    private const val SURE = 0.8
    private const val WITH_IN = 0.7
    private const val WITH_OUT = 0.55
    private const val WITH_SURE = 0.85
    /** The side of one moving with you: only after a real pass, this much quieter than the loudest second. */
    private const val PASS_DB = 10.0
    private const val SIDE = 0.8
    /**
     * "Moving with you" has to hold for this many seconds, and this far on from where it was loudest: something you pass
     * at a distance also stays much the same for a moment, right beside you.
     */
    private const val WITH_TICKS = 4
    private const val WITH_AFTER_PEAK_M = 200.0
    /** Only while you move: at a light everything around you stays with you. */
    private const val WITH_MIN_MS = 3.0
    /** Unheard this long: nothing shown any more; and forgotten. */
    const val SHOW_MS = 12_000L
    private const val FORGET_MS = 40_000L
    /** Bluetooth: slower than 15 mph nothing is worked out, and this long under it the track ends. */
    const val WEARABLE_MIN_MS = 6.7
    private const val SLOW_MS = 10_000L
    /** Your last fix can be this old; then nothing moves on until the next. */
    private const val FIX_MAX_MS = 3_000L
    /** A break in your track this long starts every track over (a tunnel, GPS off). */
    private const val GAP_MS = 8_000L
    /** Followed at once, at most. */
    private const val MAX_TRACKS = 12

    private class Track(val mac: String, val label: String, val heard: Heard, val strong: Boolean, val wearable: Boolean, val fixedKind: Boolean,
                        seed: Long, radio: AheadBehind.Radio) {
        val filter = AheadBehind(radio, seed)
        // Since the last tick: power sum, count, summed age, and front minus rear.
        var sum = 0.0; var count = 0; var age = 0.0; var diff = 0.0; var diffs = 0
        /** When it was last heard, and when the newest reading was taken (a scan's results come some seconds late). */
        var lastAt = 0L; var takenAt = 0L; var slowSince = 0L
        var where: Where? = null; var side: Where? = null; var since = 0L; var odds: AheadBehind.Odds? = null
        var said: Where? = null
        var level: Double? = null; var readings = 0
        /** Seconds in a row "with you" held; the loudest second so far, and metres driven then. */
        var withFor = 0; var peak = -200.0; var peakM = 0.0
        /** It went by: loud and near, then clearly quieter with its side known. */
        var passed = false
    }

    private val tracks = LinkedHashMap<String, Track>()
    /** Addresses the adapter's driver should hand over, lower case as it writes them ([sample]). */
    @Volatile private var wanted: Set<String> = emptySet()

    // Your track: a flat map in metres round the first fix.
    private var lat0 = Double.NaN; private var lon0 = 0.0
    private var fixAt = 0L; private var fx = 0.0; private var fy = 0.0
    private var speed = 0.0; private var ux = 0.0; private var uy = 1.0; private var headed = false
    private var tickAt = 0L
    private var lastSaidAt = 0L

    /** Your fix taken at [at] (ms, the clock everything here uses). [speedMs] / [bearing]: null when the fix has none. */
    @Synchronized
    fun fix(at: Long, lat: Double, lon: Double, speedMs: Double?, bearing: Double?, accuracyM: Double?) {
        if (accuracyM != null && accuracyM > 60) return
        if (lat0.isNaN() || (tracks.isEmpty() && (kotlin.math.abs(lat - lat0) > 0.5 || kotlin.math.abs(lon - lon0) > 0.5))) { lat0 = lat; lon0 = lon; fixAt = 0L }
        val x = (lon - lon0) * 111_320.0 * cos(Math.toRadians(lat0)); val y = (lat - lat0) * 110_540.0
        if (fixAt - at > 60_000L) fixAt = 0L // the phone's clock was set back
        if (at <= fixAt) return
        val gap = (at - fixAt) / 1000.0
        val moved = hypot(x - fx, y - fy)
        speed = speedMs ?: if (fixAt > 0 && gap in 0.2..6.0) moved / gap else speed
        if (speed > 2) {
            if (bearing != null) { val b = Math.toRadians(bearing); ux = sin(b); uy = cos(b); headed = true }
            else if (fixAt > 0 && moved > 4) { ux = (x - fx) / moved; uy = (y - fy) / moved; headed = true }
        }
        fx = x; fy = y; fixAt = at
    }

    /** Your speed at the last fix (m/s), 0 without a fresh one. */
    @Synchronized
    fun speedMs(now: Long): Double = if (now - fixAt <= FIX_MAX_MS * 3) speed else 0.0

    /**
     * [mac] is a hit worth a direction ([wants]), heard now by [heard]: starts following it, or keeps it alive.
     * [strong]: police gear for sure (Axon, AirLink...) goes before a router anyone can own when there are too many.
     * [wearable]: gear people wear too (Bluetooth, a body camera's network). [fixedKind]: it can't move (a plate camera).
     */
    @Synchronized
    fun follow(mac: String, label: String, heard: Heard, strong: Boolean, wearable: Boolean, fixedKind: Boolean, channel: Int, rssi: Int, now: Long) {
        if (!enabled) return
        val key = key(mac, heard)
        if (tracks.containsKey(key)) return
        if (wearable && speedMs(now) < WEARABLE_MIN_MS) return
        if (tracks.size >= MAX_TRACKS) {
            // The one unheard longest makes room, unless all are being heard; for a strong hit a weaker one does anyway.
            val old = tracks.values.minByOrNull { it.lastAt }?.takeIf { now - it.lastAt >= SHOW_MS }
                ?: tracks.values.filter { strong && !it.strong }.minByOrNull { it.lastAt } ?: return
            tracks.remove(key(old.mac, old.heard))
        }
        val radio = when (heard) {
            Heard.USB -> if (channel in 1..14) AheadBehind.USB_24 else if (frontRear) AheadBehind.USB_5_BOTH else AheadBehind.USB_5
            Heard.PHONE_WIFI -> AheadBehind.PHONE_WIFI
            Heard.BLUETOOTH, Heard.USB_BLUETOOTH -> AheadBehind.BLUETOOTH
        }
        // The first one after a while: time starts with it, not with the last thing followed.
        if (tracks.isEmpty()) tickAt = 0L
        val t = Track(mac.uppercase(), label, heard, strong, wearable, fixedKind, mac.uppercase().hashCode().toLong() * 31 + heard.ordinal + 1, radio)
        tracks[key] = t
        add(t, rssi, now, now, null, null)
        renew()
    }

    /** [heard] already follows [mac]. */
    @Synchronized
    fun follows(mac: String, heard: Heard): Boolean = tracks.containsKey(key(mac, heard))

    /** One frame from [mac] (lower case) as the USB adapter's driver heard it, with each antenna's level when it has two. */
    fun sample(mac: String, rssi: Int, now: Long, pathA: Int?, pathB: Int?) {
        if (mac !in wanted) return
        synchronized(this) { tracks[key(mac, Heard.USB)]?.let { add(it, rssi, now, now, pathA, pathB) } }
    }

    /** A reading by the phone's own WiFi or Bluetooth (or a USB Bluetooth adapter), taken at [at]. */
    @Synchronized
    fun reading(mac: String, rssi: Int, heard: Heard, at: Long, now: Long) {
        val t = tracks[key(mac, heard)] ?: return
        // A scan's results come in together, some seconds late: old ones say where it was, not where it is.
        if (now - at > 4_000L || at <= t.takenAt) return
        add(t, rssi, at, now, null, null)
    }

    private fun add(t: Track, rssi: Int, at: Long, now: Long, a: Int?, b: Int?) {
        t.sum += 10.0.pow(rssi / 10.0); t.count++; t.age += (now - at) / 1000.0
        if (a != null && b != null) { t.diff += a - b; t.diffs++ }
        t.lastAt = now; t.takenAt = at
    }

    /** One tick at a time; the lock of everything else is only held for moments, so neither the screen nor the driver waits for the sums. */
    private val ticking = Any()

    /**
     * Moves every track on to [now]; call it about once a second. [holding]: the address the adapter holds the channel of
     * ([com.rfsentinel.app.usb.LockOn]), so silence from it counts; [locked]: it holds some channel. Returns lines for the log.
     */
    fun tick(now: Long, holding: String? = null, locked: Boolean = holding != null): List<String> = synchronized(ticking) {
        val lines = ArrayList<String>()
        for ((t, second) in seconds(now, holding, locked)) {
            val odds = t.filter.step(second) ?: continue
            synchronized(this) {
                if (tracks[key(t.mac, t.heard)] === t) { settle(t, odds, second, now); if (now - t.lastAt <= SHOW_MS) lines += line(t, odds) }
            }
        }
        lines
    }

    /** The second up to [now] as each track heard it; empty while your position isn't known. */
    @Synchronized
    private fun seconds(now: Long, holding: String?, locked: Boolean): List<Pair<Track, AheadBehind.Second>> {
        if (now < tickAt) { forgetAll(); tickAt = 0L } // the phone's clock was set back
        val dt = (now - tickAt) / 1000.0
        if (tickAt != 0L && dt < 0.4) return emptyList()
        val fresh = headed && now - fixAt in 0..FIX_MAX_MS
        if (tracks.isNotEmpty() && tickAt != 0L && now - tickAt > GAP_MS) forgetAll()
        tracks.values.removeAll { now - it.lastAt > FORGET_MS }
        if (tracks.isEmpty()) { tickAt = if (fresh) now else tickAt; renew(); return emptyList() }
        if (!fresh) return emptyList() // [tickAt] stays: a long enough break starts over
        val step = if (tickAt == 0L) 1.0 else dt.coerceAtMost(GAP_MS / 1000.0)
        tickAt = now
        // Where you are now: the last fix, moved on for the time since.
        val late = (now - fixAt) / 1000.0
        val x = fx + ux * speed * late; val y = fy + uy * speed * late
        val slow = speed < WEARABLE_MIN_MS
        val work = ArrayList<Pair<Track, AheadBehind.Second>>()
        val each = tracks.values.iterator()
        while (each.hasNext()) {
            val t = each.next()
            if (t.wearable) {
                if (!slow) t.slowSince = 0L
                else if (t.slowSince == 0L) t.slowSince = now
                else if (now - t.slowSince > SLOW_MS) { each.remove(); continue }
            }
            val n = t.count
            val listening = when (t.heard) {
                Heard.USB -> if (holding != null && holding.equals(t.mac, ignoreCase = true)) 1.0 else if (locked) 0.1 else 0.4
                else -> 1.0
            }
            work += t to AheadBehind.Second(step, x, y, ux, uy, speed, if (n > 0) 10 * log10(t.sum / n) else null, n.coerceAtLeast(1),
                if (n > 0) (t.age / n).coerceIn(0.0, 4.0) else 0.0, listening,
                if (frontRear && t.heard == Heard.USB && t.diffs > 0) t.diff / t.diffs else null)
            t.readings = n; t.sum = 0.0; t.count = 0; t.age = 0.0; t.diff = 0.0; t.diffs = 0
        }
        renew()
        return work
    }

    /** What [t] shows from now on, given [o] after [s]. */
    private fun settle(t: Track, o: AheadBehind.Odds, s: AheadBehind.Second, now: Long) {
        t.odds = o; t.level = s.level
        // Only a clearly louder second moves the mark: one that stays with you beats its best by a hair now and then.
        if (s.level != null && s.level > t.peak + 2) { t.peak = s.level; t.peakM = t.filter.driven }
        val was = t.where
        val with = if (t.fixedKind) 0.0 else o.with
        var w = was
        if (w == Where.WITH && with < WITH_OUT || w == Where.AHEAD && o.ahead < OUT || w == Where.BEHIND && o.behind < OUT) w = null
        t.withFor = if (with >= WITH_IN) t.withFor + 1 else 0
        if (t.withFor >= WITH_TICKS && t.filter.driven - t.peakM >= WITH_AFTER_PEAK_M && s.v >= WITH_MIN_MS) w = Where.WITH
        else if (w != Where.WITH) { if (o.ahead >= IN) w = Where.AHEAD else if (o.behind >= IN) w = Where.BEHIND }
        if (w != was) { t.where = w; t.since = now }
        if (s.level != null && t.peak - s.level >= PASS_DB && max(o.ahead, o.behind) >= 0.9) t.passed = true
        val front = o.withAhead / o.with.coerceAtLeast(1e-9)
        t.side = if (w != Where.WITH || !t.passed) null else if (front >= SIDE) Where.AHEAD else if (1 - front >= SIDE) Where.BEHIND else null
    }

    private fun shown(t: Track, now: Long): Read? {
        val w = t.where ?: return null; val o = t.odds ?: return null
        if (now - t.lastAt > SHOW_MS || t.wearable && speedMs(now) < WEARABLE_MIN_MS) return null
        val likely = when (w) { Where.AHEAD -> o.ahead < SURE; Where.BEHIND -> o.behind < SURE; Where.WITH -> o.with < WITH_SURE }
        return Read(w, likely, t.side, t.since, o)
    }

    /** What to show for [mac] (any case), null while it isn't clear, not heard, or not followed. */
    @Synchronized
    fun read(mac: String, now: Long = System.currentTimeMillis()): Read? {
        if (!enabled) return null
        // The adapter's word first: it hears a hit many times a second, the phone's WiFi every half minute.
        for (h in Heard.entries) tracks[key(mac, h)]?.let { t -> shown(t, now)?.let { return it } }
        return null
    }

    /** [mac] is being heard while you drive, but which way isn't clear (yet): worth a "working it out". */
    @Synchronized
    fun workingOn(mac: String, now: Long = System.currentTimeMillis()): Boolean =
        enabled && headed && now - fixAt <= FIX_MAX_MS && speed >= 3 && read(mac, now) == null &&
            Heard.entries.any { h -> tracks[key(mac, h)]?.let { now - it.lastAt <= SHOW_MS } == true }

    /** Something is being followed: the position is needed every second. */
    @Synchronized
    fun active(now: Long = System.currentTimeMillis()): Boolean = enabled && tracks.values.any { now - it.lastAt <= FORGET_MS }

    /** A state to say out loud. */
    class Callout(val mac: String, val label: String, val read: Read)

    /**
     * The next state worth saying, once each: a hit that turned out ahead, that you passed, or that moves with you. Only
     * when sure, at most one every [gapMs]; [same] tells whether two addresses are one device (a router's two radios).
     */
    @Synchronized
    fun callout(now: Long, gapMs: Long = 3_000L, same: (String, String) -> Boolean = { a, b -> a == b }): Callout? {
        if (!enabled || now - lastSaidAt < gapMs) return null
        for (t in tracks.values) {
            val r = shown(t, now) ?: continue
            if (r.likely || t.said == r.where) continue
            val twin = tracks.values.any { it !== t && it.said == r.where && now - it.lastAt <= SHOW_MS && same(it.mac, t.mac) }
            t.said = r.where
            if (twin) continue
            lastSaidAt = now
            return Callout(t.mac, t.label, r)
        }
        return null
    }

    /** The scan stopped or the setting went off: nothing is followed, your track is forgotten. */
    @Synchronized
    fun reset() { forgetAll(); tickAt = 0L; lastSaidAt = 0L; lat0 = Double.NaN; fixAt = 0L; headed = false; speed = 0.0 }

    private fun forgetAll() { tracks.clear(); renew() }

    private fun renew() {
        val now = HashSet<String>()
        for (t in tracks.values) if (t.heard == Heard.USB) now += t.mac.lowercase()
        if (now != wanted) wanted = now
    }

    private fun key(mac: String, heard: Heard) = "${heard.ordinal}${mac.uppercase()}"

    /** One line a second per track for the adapter's log (no address): the odds, what is shown, the reading, your speed. */
    private fun line(t: Track, o: AheadBehind.Odds): String {
        val radio = when (t.heard) { Heard.USB -> "USB"; Heard.PHONE_WIFI -> "phone WiFi"; Heard.BLUETOOTH -> "Bluetooth"; Heard.USB_BLUETOOTH -> "USB Bluetooth" }
        val state = t.where?.let { w -> w.name.lowercase() + (t.side?.let { "/" + it.name.lowercase() } ?: "") } ?: "-"
        return "direction: ${t.label.take(28)} ($radio): $state | ahead %.2f behind %.2f with %.2f | ".format(java.util.Locale.US, o.ahead, o.behind, o.with) +
            (t.level?.let { "%.0f dBm x%d".format(java.util.Locale.US, it, t.readings) } ?: "not heard") +
            " | %.0f m/s, %.0f m since first heard".format(java.util.Locale.US, speed, t.filter.driven)
    }

    /** Police-type hits get a direction: in-car and worn gear, vehicle routers, plate cameras. Not your watchlist, not trackers. */
    fun wants(hits: List<Hit>): Hit? = hits.firstOrNull {
        !it.listOnly && (it.category == Category.BODY_CAM || it.category == Category.PUBLIC_SAFETY || it.category == Category.ALPR)
    }
}
