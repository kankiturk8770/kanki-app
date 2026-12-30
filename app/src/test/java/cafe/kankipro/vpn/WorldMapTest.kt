package cafe.kankipro.vpn

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 1.57.3, 1.57.5: the map's camera, line, radar and pins, for a user in any country of the world and a server in any other */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w600dp-h900dp-mdpi")
class WorldMapTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; ThemeState.snap("kanki") }

    private fun pass(ms: Long) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    /** changes the state and lets exactly the frame that shows it be drawn */
    private fun frame(block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    private val phone = Density(2.75f)
    private fun px(dp: Float) = dp * phone.density
    private val label = IntSize(98, 58)

    /** the map of a phone (dp), with the place chip in its corner, and [cover] of it under a notice */
    private fun map(w: Int, h: Int, rtl: Boolean = true, cover: Float = 0f): MapFrame {
        val chip = Size(px(minOf(200f, w * .56f) + 20f), px(38f))
        return MapFrame(IntSize(px(w.toFloat()).toInt(), px(h.toFloat()).toInt()), phone, px(cover), Rect(Offset(if (rtl) px(w.toFloat()) - chip.width else 0f, 0f), chip))
    }

    private val phones = listOf(map(320, 170), map(360, 240), map(393, 290, rtl = false), map(600, 300), map(360, 240, cover = 100f))

    private fun scene(f: MapFrame, pin: MapPin?, user: Geo?, iso: String?, route: RouteMode) = mapScene(f, listOfNotNull(pin), user, iso, route, label)

    private fun MapFrame.at(s: MapScene, g: Geo) = s.shot.view.project(g, w, h)
    private fun MapFrame.holds(r: Rect) = r.left >= -.5f && r.top >= cover - .5f && r.right <= w + .5f && r.bottom <= h + .5f
    private fun MapFrame.pinAt(o: Offset) = Rect(o.x - px(BADGE_ON / 2), o.y - px(POLE_ON + BADGE_ON), o.x + px(BADGE_ON / 2), o.y)

    private val iran = Geo(35.7, 51.4)
    private val de = MapPin(Geo(50.1, 8.7), "DE", true)
    private val tr = MapPin(Geo(41.0, 29.0), "TR", true)

    /** every country there is on the map, each as the place of a user and of a server (nobody connects from the south pole) */
    private val world: List<Pair<String, Geo>> by lazy {
        MapData.load(rule.activity)
        java.util.Locale.getISOCountries().filter { it != "AQ" }.mapNotNull { iso -> geoOfIso(iso)?.let { iso to it } }
    }

    /**
     * the packed map (tools/packmap.py) is all of Natural Earth: every country with a border and the label point it always had, the cut along 180° and the south
     * pole never drawn as a border, and a damaged file is no map at all, not a crash
     */
    @Test
    fun the_packed_map_holds_the_whole_world() {
        val land = MapData.load(rule.activity)
        assertEquals(242, land.size)
        assertEquals("countries without a code", 3, land.count { it.iso.isEmpty() })
        assertEquals("two islands have the code of their country", 237, land.filter { it.iso.isNotEmpty() }.map { it.iso }.toSet().size)
        for (c in land) {
            assertFalse("${c.iso} has no border", c.border.isEmpty)
            assertTrue("${c.iso}: ${c.minLon}..${c.maxLon} ${c.minLat}..${c.maxLat}", c.minLon >= -180f && c.maxLon <= 180f && c.minLat >= -90f && c.maxLat <= 90f && c.maxLon >= c.minLon && c.maxLat >= c.minLat)
            if (c.iso.isNotEmpty()) MapData.label(c.iso).let { g -> assertTrue("${c.iso}: label $g", g != null && g.lat in -90.0..90.0 && g.lon in -180.0..180.0) }
        }
        // the numbers of the source file itself
        val labels = mapOf("IR" to Geo(32.166225, 54.931495), "NO" to Geo(61.357092, 9.679975), "RU" to Geo(58.249357, 44.686469), "GL" to Geo(74.319387, -39.335251), "IS" to Geo(64.779286, -18.673711), "CA" to Geo(60.324287, -101.9107), "FJ" to Geo(-17.826099, 177.975427))
        for ((iso, geo) in labels) assertEquals(iso, geo, MapData.label(iso))
        assertEquals(MapData.label("IR"), MapData.label("ir"))
        // the seam: closed in the filled shape, not a line of the border
        fun lines(p: Path): List<Pair<Offset, Offset>> {
            val f = p.asAndroidPath().approximate(.01f)
            return (0 until f.size / 3 - 1).filter { f[it * 3] != f[it * 3 + 3] }.map { Offset(f[it * 3 + 1], f[it * 3 + 2]) to Offset(f[it * 3 + 4], f[it * 3 + 5]) }
        }
        fun cut(l: Pair<Offset, Offset>) = l.toList().all { abs(it.x) > 179.99f } || l.toList().all { it.y > 89.9f }
        for (iso in listOf("RU", "FJ", "AQ")) {
            val c = land.first { it.iso == iso }
            assertTrue("$iso reaches the seam", lines(c.path).any { cut(it) })
            assertFalse("$iso: the seam is drawn", lines(c.border).any { cut(it) })
        }
        val file = rule.activity.assets.open("countries.bin").use { it.readBytes() }
        assertEquals(242, MapData.read(file).size)
        for (bad in listOf(ByteArray(0), file.copyOf(file.size / 2), file.copyOf(file.size - 1), "KMAP1".toByteArray() + file.drop(5)))
            assertTrue("a damaged file of ${bad.size} bytes", runCatching { MapData.read(bad) }.exceptionOrNull() is java.io.IOException)
    }

    /**
     * not connected: a user of any country is in a regional view of their own place, with the dot and its name clear of the chip, a notice and every edge. «You» is
     * the only mark there: no flag of a server, also of one in the user's own country, and no place of a server
     */
    @Test
    fun a_disconnected_user_is_in_view_in_every_country() {
        assertTrue("${world.size} countries", world.size > 170)
        for (f in phones) for ((iso, geo) in world) for (user in listOf(geo, null)) for (pin in listOf(de, tr, null)) {
            val s = scene(f, pin, user, iso, RouteMode.NONE)
            val at = "$iso ${f.size} ${pin?.iso}"
            assertEquals(at, MapFocus.USER, s.shot.focus)
            assertEquals(at, geo, s.shot.you)
            val you = f.at(s, geo)
            val tag = Rect(you + s.shot.tag, Size(label.width.toFloat(), label.height.toFloat()))
            for (r in listOf(Rect(you, px(YOU_WAVE)), tag)) {
                assertTrue("$at: $r in the map", f.holds(r))
                assertFalse("$at: $r under the chip", r.overlaps(f.corner))
            }
            assertTrue("$at: $you is near the middle", abs(you.x - f.w / 2) < f.w * .36f && abs(you.y - (f.h + f.cover) / 2) < (f.h - f.cover) * .36f)
            assertTrue("$at: a regional view", s.shot.view.lon1 - s.shot.view.lon0 in HOME_SPAN - .01..HOME_SPAN * 3)
            assertFalse("$at: a flag beside «you»", s.marks.shown)
            assertEquals("$at: places of servers", emptyList<Geo>(), s.marks.dots)
        }
    }

    /** connected: any two places on earth are both in view with everything that belongs to them, and the line between them is a real curve; or they are near and there is no line at all */
    @Test
    fun any_two_places_on_earth_fit_the_map() {
        var far = 0
        var near = 0
        for (f in phones) for ((iso, geo) in world) for ((to, end) in world) for (route in listOf(RouteMode.PENDING, RouteMode.LIVE)) {
            val s = scene(f, MapPin(end, to, true), geo, iso, route)
            val at = "$iso→$to ${f.size} cover ${f.cover}"
            val b = f.at(s, end)
            assertTrue("$at: the server is shown", s.marks.shown)
            assertTrue("$at: one earth", s.shot.view.lon1 - s.shot.view.lon0 <= if (f.h - f.cover < px(200f)) 520.001 else 360.001)
            if (s.shot.focus == MapFocus.LOCAL) {
                near++
                assertNull("$at: no second mark on the radar", s.shot.you)
                assertTrue("$at: the radar is whole", f.holds(Rect(b, minOf(px(RADAR), (f.h - f.cover) * .42f))))
                assertFalse("$at: the radar's flag under the chip", Rect(b, px(BADGE_ON / 2)).overlaps(f.corner))
                continue
            }
            far++
            assertEquals(at, MapFocus.ROUTE, s.shot.focus)
            val a = f.at(s, geo)
            val tag = Rect(a + s.shot.tag, Size(label.width.toFloat(), label.height.toFloat()))
            for (r in listOf(Rect(a, px(YOU_WAVE)), tag, f.pinAt(b))) {
                assertTrue("$at: $r in the map", f.holds(r))
                assertFalse("$at: $r under the chip", r.overlaps(f.corner))
            }
            assertTrue("$at: a line of ${(b - a).getDistance()}", (b - a).getDistance() >= px(72f) - .5f)
            val c = arcControl(a, b, px(40f), arcTop(f.h, f.cover))
            for (i in 0..40) {
                val t = i / 40f
                val p = a * ((1 - t) * (1 - t)) + c * (2 * t * (1 - t)) + b * (t * t)
                assertFalse("$at: the line at $t runs over the name", tag.contains(p))
                assertTrue("$at: the line at $t leaves the map: $p", p.x in 0f..f.w && p.y in 0f..f.h)
            }
        }
        assertTrue("$far far, $near near", far > near * 5 && near > 500)
    }

    /** the name over the flag of a northern server (the Netherlands, Sweden, …) keeps clear of the signs of the header right above the map, not only of its edge */
    @Test
    fun a_northern_servers_name_has_room_above_it() {
        for (f in listOf(map(393, 290), map(360, 240), map(411, 312, rtl = false))) for ((from, user) in listOf("IR" to iran, "TR" to tr.geo, "EG" to Geo(30.0, 31.2))) for (to in listOf("NL", "GB", "SE", "FI", "NO")) {
            val s = scene(f, MapPin(geoOfIso(to)!!, to, true), user, from, RouteMode.LIVE)
            assertEquals(MapFocus.ROUTE, s.shot.focus)
            val name = f.at(s, geoOfIso(to)!!).y - px(POLE_ON + BADGE_ON + NAME_H)
            assertTrue("$from→$to ${f.size}: ${name / phone.density} dp", name >= px(MAP_INSET + 12f) - .5f)
        }
    }

    /** one city, two cities of one country and two neighbours have no line; two ends of a wide country do, and a place that is not known has none */
    @Test
    fun only_a_real_distance_gets_a_line() {
        val f = map(360, 240)
        fun focus(a: Geo?, isoA: String?, b: Geo, isoB: String) = scene(f, MapPin(b, isoB, true), a, isoA, RouteMode.LIVE).shot.focus
        assertEquals("Ankara → Istanbul", MapFocus.LOCAL, focus(Geo(39.9, 32.9), "TR", Geo(41.0, 29.0), "TR"))
        assertEquals("Berlin → Frankfurt", MapFocus.LOCAL, focus(Geo(52.5, 13.4), "DE", Geo(50.1, 8.7), "DE"))
        assertEquals("Shanghai → Hong Kong", MapFocus.LOCAL, focus(Geo(31.2, 121.5), "CN", Geo(22.3, 114.2), "CN"))
        assertEquals("Amsterdam → Brussels", MapFocus.LOCAL, focus(Geo(52.4, 4.9), "NL", Geo(50.8, 4.35), "BE"))
        assertEquals("a place nobody knows", MapFocus.LOCAL, focus(null, null, de.geo, "DE"))
        assertEquals("Vladivostok → Moscow", MapFocus.ROUTE, focus(Geo(43.1, 131.9), "RU", Geo(55.8, 37.6), "RU"))
        assertEquals("Los Angeles → New York", MapFocus.ROUTE, focus(Geo(34.0, -118.2), "US", Geo(40.7, -74.0), "US"))
        assertEquals("Tehran → Istanbul", MapFocus.ROUTE, focus(iran, "IR", tr.geo, "TR"))
        // while it connects and once it is live the camera is in one and the same place: it never starts twice
        for ((a, iso) in listOf(iran to "IR", Geo(39.9, 32.9) to "TR")) assertEquals(scene(f, tr, a, iso, RouteMode.PENDING).shot, scene(f, tr, a, iso, RouteMode.LIVE).shot)
    }

    /** America and Japan meet over the Pacific, Fiji and New Zealand too: the view goes past 180° instead of around the whole earth */
    @Test
    fun the_short_way_round_the_earth_is_taken() {
        val f = map(393, 290)
        for ((a, b) in listOf(Geo(37.4, -122.0) to Geo(35.7, 139.7), Geo(-17.7, 178.0) to Geo(37.4, -122.0), Geo(35.7, 139.7) to Geo(39.0, -77.0))) {
            val s = scene(f, MapPin(b, "XX", true), a, "YY", RouteMode.LIVE)
            assertTrue("$a → $b: ${s.shot.view}", s.shot.view.lon1 - s.shot.view.lon0 < 260)
            assertTrue(s.shot.view.lon1 > 180 || s.shot.view.lon0 < -180)
        }
    }

    /** the camera starts where it is, never jumps, and ends exactly on the user: far, near, over the date line, with the server changed on the way and with a second change halfway */
    @Test
    fun the_camera_never_jumps() {
        val f = map(393, 290)
        val us = MapPin(Geo(37.4, -122.0), "US", true)
        val jp = Geo(35.7, 139.7)
        fun of(pin: MapPin, user: Geo, iso: String, route: RouteMode) = scene(f, pin, user, iso, route)
        val ways = listOf(
            of(de, iran, "IR", RouteMode.NONE) to 0L, of(de, iran, "IR", RouteMode.PENDING) to 300L, of(de, iran, "IR", RouteMode.LIVE) to 700L, of(tr, iran, "IR", RouteMode.LIVE) to 200L,
            of(tr, iran, "IR", RouteMode.NONE) to 500L, of(tr, Geo(39.9, 32.9), "TR", RouteMode.NONE) to 500L, of(tr, Geo(39.9, 32.9), "TR", RouteMode.LIVE) to 250L, of(tr, Geo(39.9, 32.9), "TR", RouteMode.NONE) to 500L,
            of(us, jp, "JP", RouteMode.NONE) to 500L, of(us, jp, "JP", RouteMode.LIVE) to 500L, of(us, jp, "JP", RouteMode.NONE) to 500L,
        )
        var next by mutableStateOf(ways[0].first)
        lateinit var stage: MapStage
        rule.setContent {
            stage = remember { MapStage(next, f.size) }
            LaunchedEffect(next.shot) { stage.move(next.shot, f.size, settled = true) }
            LaunchedEffect(next.marks) { stage.show(next.marks) }
        }
        rule.waitForIdle()
        var whole = 0.0
        for ((i, way) in ways.withIndex()) {
            val (to, ms) = way
            var before = stage.view
            if (stage.t >= 1f) whole = 0.0 // else the last move is still under way
            rule.runOnUiThread { next = to }
            rule.waitForIdle()
            whole += abs(nearLon(to.shot.view.lon, before.lon) - before.lon) + abs(to.shot.view.lat0 - before.lat0) + abs((to.shot.view.lon1 - to.shot.view.lon0) - (before.lon1 - before.lon0))
            repeat((ms / 16).toInt()) {
                rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
                val v = stage.view
                val step = abs(nearLon(v.lon, before.lon) - before.lon) + abs(v.lat0 - before.lat0) + abs((v.lon1 - v.lon0) - (before.lon1 - before.lon0))
                assertTrue("way $i, frame $it: $step of $whole", step <= whole * .13 + 1e-6) // the fastest frame of its curve; a jump is the whole way
                before = v
            }
        }
        assertEquals("on the user", ways.last().first.shot, stage.shot)
        assertEquals(1f, stage.t, 0f)
        assertEquals(jp, stage.you)
        assertEquals("the name is whole again", 1f, stage.youSeen, 0f)
        assertEquals("the flag is on its pole", 0f, stage.landed, 0f)
    }

    /** the camera needs 380 ms there and 380 ms back, and a near server's «you» is gone with it */
    @Test
    fun the_camera_arrives_in_time() {
        val f = map(360, 240)
        val ankara = Geo(39.9, 32.9)
        var next by mutableStateOf(scene(f, tr, ankara, "TR", RouteMode.NONE))
        lateinit var stage: MapStage
        rule.setContent { stage = remember { MapStage(next, f.size) }; LaunchedEffect(next.shot) { stage.move(next.shot, f.size, settled = true) } }
        rule.waitForIdle()
        assertEquals(1f, stage.youSeen, 0f)
        frame { next = scene(f, tr, ankara, "TR", RouteMode.PENDING) }
        pass(200)
        assertTrue("on its way: ${stage.t} ${stage.youSeen}", stage.t > 0f && stage.t < 1f && stage.youSeen > 0f && stage.youSeen < 1f)
        pass(140)
        assertTrue(stage.t < 1f)
        pass(50)
        assertEquals(listOf(1f, 0f, 1f), listOf(stage.t, stage.youSeen, stage.landed))
        frame { next = scene(f, tr, ankara, "TR", RouteMode.NONE) }
        pass(340)
        assertTrue(stage.t < 1f)
        pass(50)
        assertEquals(listOf(1f, 1f, 0f), listOf(stage.t, stage.youSeen, stage.landed))
    }

    /**
     * the phone stops for 400 ms in the middle of a move (the land of the new view is heavy to draw): the camera goes on from where it was seen, for a server and a
     * user in any country, there and back. An animation that counts the stop too would be at its end in that one frame
     */
    @Test
    fun a_late_frame_is_no_jump() {
        val f = map(393, 290)
        for ((iso, user) in listOf("TR" to tr.geo, "IR" to iran, "JP" to Geo(35.7, 139.7))) for (to in listOf("NL", "SE", "DE", "TR", "US", "AU")) {
            val pin = MapPin(geoOfIso(to)!!, to, true)
            fun of(route: RouteMode) = scene(f, pin, user, iso, route)
            val stage = MapStage(of(RouteMode.NONE), f.size)
            for (route in listOf(RouteMode.PENDING, RouteMode.NONE)) for (late in listOf(1, 5, 12)) {
                val next = of(if (late == 5) if (route == RouteMode.NONE) RouteMode.PENDING else RouteMode.NONE else route)
                fun MapView.apart(o: MapView) = abs(nearLon(lon, o.lon) - o.lon) + abs(lat0 - o.lat0) + abs((lon1 - lon0) - (o.lon1 - o.lon0))
                val whole = next.shot.view.apart(stage.view)
                val clock = BroadcastFrameClock()
                var before = stage.view
                var frames = 0
                runBlocking {
                    val move = launch(Dispatchers.Unconfined + clock) { stage.move(next.shot, f.size, settled = true) }
                    var now = 0L
                    while (move.isActive) {
                        clock.sendFrame(now)
                        now += (if (++frames == late) 400 else 16) * 1_000_000L
                        val step = stage.view.apart(before)
                        assertTrue("$iso→$to $route, frame $frames after a stop at $late: $step of $whole", step <= whole * .22 + 1e-6)
                        before = stage.view
                        assertTrue(frames < 60)
                    }
                }
                assertEquals(next.shot, stage.shot)
                assertEquals(1f, stage.t, 0f)
                assertTrue("$frames frames", frames > 20 || whole == 0.0)
            }
        }
    }

    /** the exit's exact place comes about a second after the tunnel: the line goes with the pin and is not drawn again; every light of a new line starts from zero */
    @Test
    fun the_lights_start_at_the_user_every_time() {
        var live by mutableStateOf(true)
        var pin by mutableStateOf(de)
        lateinit var m: RouteMotion
        var sec: () -> Float? = { null }
        rule.setContent { m = rememberRoute(live, pin); sec = m.seconds() }
        rule.waitForIdle()
        pass(200)
        assertTrue("on its way: ${m.trace}", m.trace > 0f && m.trace < 1f)
        assertNull("no light before the line is whole", sec())
        pass(300)
        assertEquals(1f, m.trace, 0f)
        assertTrue("from the user, not from halfway: ${sec()}", sec()!! < .1f)
        pass(800)
        val gen = m.gen
        val before = sec()!!
        frame { pin = de.copy(geo = Geo(52.5, 13.4)) }
        assertEquals("the same line", gen, m.gen)
        assertEquals(Geo(52.5, 13.4), m.to!!.geo)
        assertEquals("drawn whole, its lights go on", 1f, m.trace, 0f)
        assertTrue(sec()!! >= before)
        // down, and up again before the old line is gone: nothing of its lights is left
        frame { live = false }
        pass(100)
        assertTrue("fading: ${m.alpha}", m.alpha > 0f && m.alpha < 1f)
        assertEquals("line and lights together", 1f, m.trace, 0f)
        frame { live = true }
        var shown = 0
        repeat(80) {
            rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
            val s = sec()
            if (m.gen == gen) assertTrue("the old one only fades", m.alpha < 1f && m.trace == 1f)
            else if (s != null) { shown++; assertEquals(1f, m.trace, 0f); assertTrue("light $s after $shown frames", s <= shown * .017f + .001f) }
        }
        assertTrue(shown > 10)
        frame { live = false }
        pass(190)
        assertTrue("220 ms: ${m.alpha}", m.alpha > 0f)
        pass(50)
        assertEquals(listOf(0f, 0f), listOf(m.alpha, m.trace))
        assertNull(sec())
    }

    /** another country: the old pin fades where it stood and the new one appears where it belongs, never anywhere between */
    @Test
    fun a_pin_never_travels_between_two_countries() {
        val f = map(360, 240)
        var next by mutableStateOf(scene(f, de, iran, "IR", RouteMode.LIVE))
        lateinit var stage: MapStage
        rule.setContent { stage = remember { MapStage(next, f.size) }; LaunchedEffect(next.marks) { stage.show(next.marks) } }
        rule.waitForIdle()
        frame { next = scene(f, tr, iran, "IR", RouteMode.LIVE) }
        repeat(20) {
            assertEquals(tr.geo, stage.pinGeo)
            if (stage.goneSeen > 0f) assertEquals(de.geo, stage.gone!!.geo)
            assertEquals("one goes as the other comes", 1f, stage.goneSeen + stage.pinSeen, .001f)
            if (it == 14) assertEquals("the pin is there after 200 ms", 1f, stage.pinSeen, 0f)
            rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
        }
        // the same country, a better place: that one glides
        val moved = tr.copy(geo = Geo(39.9, 32.9))
        frame { next = scene(f, moved, iran, "IR", RouteMode.LIVE) }
        pass(100)
        assertTrue("between the two: ${stage.pinGeo}", stage.pinGeo!!.lon > tr.geo.lon && stage.pinGeo!!.lon < moved.geo.lon)
        assertEquals(1f, stage.pinSeen, 0f)
    }

    /** a near server: every light around its flag is a circle around the flag's own centre, in every theme; nothing lies aside, and nothing is left 250 ms after the end */
    @Test
    fun the_radar_is_round_and_centred_on_the_flag() {
        val ankara = Geo(39.9, 32.9)
        var route by mutableStateOf(RouteMode.NONE)
        rule.setContent { Box(Modifier.size(360.dp, 260.dp).background(Color.Black)) { WorldMap(emptyList(), listOf(tr), ankara, "TR", route) } }
        val screen = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        fun light(): (Offset) -> Float {
            val b = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { screen.draw(android.graphics.Canvas(b)) }
            return { o -> Color(b.getPixel(o.x.toInt(), o.y.toInt())).let { maxOf(it.red, it.green, it.blue) } }
        }
        val centre = Offset(180f, 130f)
        for (theme in Themes) {
            rule.runOnUiThread { ThemeState.snap(theme.id); route = RouteMode.LIVE }
            pass(460 + 40)
            val at = light()
            // the rings between the flag and the farthest wave, on every side but the top (the country's name): each part of a ring is as bright as the others
            for (r in listOf(30f, 34f, 40f, 46f)) {
                val parts = (0 until 6).map { q -> (0 until 10).map { ((q * 40 - 30 + it * 4) * PI.toFloat() / 180).let { a -> at(centre + Offset(cos(a), sin(a)) * r) } }.average() }
                assertTrue("${theme.id}, $r dp: $parts", parts.max() - parts.min() < .05)
                assertTrue("${theme.id}, $r dp: $parts", r > 40f || parts.min() > .02)
            }
            rule.runOnUiThread { route = RouteMode.NONE }
            pass(500)
            val off = light()
            val left = (0 until 60).maxOf { off(centre + Offset(cos(it * PI.toFloat() / 30), sin(it * PI.toFloat() / 30)) * 45f) }
            assertTrue("${theme.id}: $left is left of the radar", left < .55f)
        }
    }
}
