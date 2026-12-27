package cafe.kankipro.vpn

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

// دوربین نقشه: برای هر کاربر و هر سرور در هر جای جهان، قاب درست را حساب می‌کند ([mapScene]) و نرم به آن می‌رسد ([MapStage]). هیچ کشور یا
// منطقه‌ای اسم برده نمی‌شود؛ همه‌چیز فقط از روی مختصات دو سر است.

/** سنجاق سرور (dp): قطر پرچم، بلندی میله، و جای برچسب نام بالای پرچم با فاصله‌اش */
internal const val BADGE_ON = 21f
internal const val POLE_ON = 15f
internal const val NAME_H = 24f

/** نیم‌پهنای برچسب نام کشورها، و فاصله‌ی همیشگی هر نشان از لبه‌ی نقشه (dp) */
private const val NAME_HALF = 44f
internal const val MAP_INSET = 4f

/** بزرگ‌ترین حلقه‌ی رادار اتصال محلی (dp) */
internal const val RADAR = 54f

/** زوم منطقه‌ای: کمترین پهنای نقشه به درجه، وقتی روی خود کاربر است، وقتی مسیر دو کشور دیده می‌شود، و وقتی فقط سرور نزدیک */
internal const val HOME_SPAN = 44.0
internal const val ROUTE_SPAN = 25.0
internal const val LOCAL_SPAN = 24.0

/** نزدیک‌تر از این (درجه روی نقشه) مسیر خطی ندارد: دو کشور همسایه، و دو شهر یک کشور (کشورهای پهناور بیشتر از این فاصله دارند و خط می‌گیرند) */
private const val NEAR_DEG = 6.0
private const val NEAR_HOME_DEG = 20.0

/** کوتاه‌تر از این (dp روی صفحه) خط کمان مچاله می‌شود */
private const val ARC_MIN = 72f

/** حاشیه‌ی دلخواه هر نشان تا لبه‌های نقشه (سهم از پهنا و بلندی)؛ جایی که خشکی هنوز محو نشده */
private const val SIDE_SHARE = .16f
private const val EDGE_SHARE = .16f

/** زمان حرکت دوربین: برگشتن روی کاربر، و هر حرکت دیگر */
private const val CAMERA_MS = 450
private const val CAMERA_BACK_MS = 380

/** سنجاق سرور: سر جای خودش پیدا یا محو می‌شود */
internal const val PIN_MS = 200

/** دوربین روی چیست: خود کاربر (قطع)، دو سر یک مسیر دور، یا سرور نزدیکی که رادار می‌گیرد و خط ندارد */
internal enum class MapFocus { USER, ROUTE, LOCAL }

/** قاب نقشه (پیکسل): [cover] نوار بالا که زیر هشدار است، و [corner] گوشه‌ای که چیپ موقعیت گرفته */
internal class MapFrame(val size: IntSize, val density: Density, val cover: Float = 0f, val corner: Rect = Rect.Zero) {
    val w = size.width.toFloat()
    val h = size.height.toFloat()
}

/** چیزهایی که با دوربین می‌روند: نما، نقطه‌ی کاربر (null: دیده نمی‌شود) و گوشه‌ی برچسب «شما» نسبت به آن (پیکسل) */
internal data class MapShot(val focus: MapFocus, val view: MapView, val you: Geo?, val tag: Offset)

/** نشان سرورها: سرور فعال ([pin])، این که سنجاقش در این قاب دیده شود ([shown])، و نقطه‌ی همه‌ی سرورها */
internal data class MapMarks(val pin: MapPin?, val shown: Boolean, val dots: List<Geo>)

/** یک نمای کامل نقشه، همه با طول و عرض جغرافیایی */
internal data class MapScene(val shot: MapShot, val marks: MapMarks, val userIso: String?)

// ------------------------------------------------------------------ قاب

/** نقطه‌ای که باید در قاب باشد، با جایی که نشانش از هر طرف آن می‌گیرد (پیکسل؛ [room] نسبت به خود نقطه) */
internal class MapSpot(val geo: Geo, val room: Rect)

/**
 * نزدیک‌ترین نمایی که همه‌ی [spots] با جای نشان‌هایشان کامل در قاب [w]×[h] باشند، و هیچ‌وقت باریک‌تر از [span] درجه نباشد. مرکزش وسط همان چیزهایی
 * است که دیده می‌شوند، نه وسط مختصات. دو نقطه از راه کوتاه‌تر دور زمین کنار هم می‌آیند (آمریکا و ژاپن از روی اقیانوس آرام). [widest]: بیشترین پهنای
 * نما به درجه.
 */
internal fun fitView(spots: List<MapSpot>, w: Float, h: Float, span: Double, widest: Double = EARTH): MapView {
    val xs = spots.map { nearLon(it.geo.lon, spots[0].geo.lon) }
    val ys = spots.map { -it.geo.lat }
    // پیکسل بر درجه: هر جفت نقطه یک سقف می‌گذارد، در هر جهت جدا
    var k = minOf(w / span, h / (span * MIN_TALL))
    fun cap(at: List<Double>, full: Float, before: (Rect) -> Float, after: (Rect) -> Float) {
        for (i in spots.indices) for (j in spots.indices) if (at[i] > at[j]) {
            k = minOf(k, (full - after(spots[i].room) + before(spots[j].room)).coerceAtLeast(full * TIGHT) / (at[i] - at[j]))
        }
    }
    cap(xs, w, { it.left }, { it.right })
    cap(ys, h, { it.top }, { it.bottom })
    k = maxOf(k, w / widest)
    fun start(at: List<Double>, full: Float, before: (Rect) -> Float, after: (Rect) -> Float): Double {
        val from = spots.indices.minOf { at[it] * k + before(spots[it].room) }
        val to = spots.indices.maxOf { at[it] * k + after(spots[it].room) }
        return ((from + to - full) / 2) / k
    }
    val lon0 = start(xs, w, { it.left }, { it.right })
    val top = -start(ys, h, { it.top }, { it.bottom })
    return MapView(lon0, lon0 + w / k, top, top - h / k)
}

/** یک دور کامل زمین؛ و پهن‌ترین نما، برای دو سر شمال و جنوب زمین در نقشه‌ی کوتاه: لبه‌های محوش کمی از دور بعدی زمین را دارند */
private const val EARTH = 360.0
private const val EARTH_MORE = 520.0

/** بلندی نما هیچ‌وقت کمتر از این سهم پهنای خواسته‌شده نیست (صفحه‌ی خیلی پهن) */
private const val MIN_TALL = .5

/** قاب خیلی کوتاه، که نشان‌ها در آن جا نمی‌شوند: دو سر دست‌کم این سهم از قاب از هم دورند */
private const val TIGHT = .12f

/** فاصله‌ی دو نقطه روی نقشه (درجه)، از راه کوتاه‌تر دور زمین */
internal fun mapDegrees(a: Geo, b: Geo): Double = hypot(nearLon(b.lon, a.lon) - a.lon, b.lat - a.lat)

/** جای یک سنجاق کامل دور پای میله‌اش؛ [pole] بلندی میله */
private fun Density.pinRoom(pole: Float): Rect =
    Rect(-NAME_HALF.dp.toPx(), -(pole + BADGE_ON + NAME_H).dp.toPx(), NAME_HALF.dp.toPx(), 10.dp.toPx())

/**
 * صحنه‌ی نقشه برای کاربری در [user] (یا فقط کشور [userIso]) و سرور انتخاب‌شده‌ی [pins]، هر جای جهان که باشند:
 *  - قطع: زوم منطقه‌ای روی خود کاربر؛ سنجاق سرور فقط اگر کامل و دور از «شما» در همان قاب بیفتد.
 *  - در حال اتصال یا وصل، مسیر دور: هر دو سر با جای سنجاق و برچسب‌هایشان در قاب.
 *  - مسیر نزدیک، یا جای کاربر نامعلوم: دوربین روی خود سرور، بی خط و بی «شما».
 * [label]: اندازه‌ی برچسب «شما».
 */
internal fun mapScene(frame: MapFrame, pins: List<MapPin>, user: Geo?, userIso: String?, route: RouteMode, label: IntSize): MapScene {
    val home = user ?: geoOfIso(userIso)
    val sel = pins.firstOrNull { it.selected }
    val focus = when {
        route == RouteMode.NONE || sel == null -> MapFocus.USER
        home == null || mapDegrees(home, sel.geo) < (if (userIso != null && userIso.equals(sel.iso, ignoreCase = true)) NEAR_HOME_DEG else NEAR_DEG) -> MapFocus.LOCAL
        else -> MapFocus.ROUTE
    }
    val plan = Plan(frame, home, sel, label)
    val shot = plan.shot(focus, pins) ?: plan.shot(MapFocus.LOCAL, pins) ?: plan.shot(MapFocus.USER, pins)
    checkNotNull(shot) { "the user's own view always fits" }
    val shown = sel != null && (shot.focus != MapFocus.USER || plan.clear(shot, sel))
    return MapScene(shot, MapMarks(sel, shown, pins.map { it.geo }), userIso)
}

private class Plan(val f: MapFrame, val home: Geo?, val sel: MapPin?, val label: IntSize) {
    private val inset = with(f.density) { MAP_INSET.dp.toPx() }
    private val pin = with(f.density) { pinRoom(POLE_ON) }
    private val wave = with(f.density) { YOU_WAVE.dp.toPx() }
    private val gap = with(f.density) { YOU_GAP.dp.toPx() }
    private val lift = with(f.density) { MIN_LIFT.toPx() }
    private val air = with(f.density) { TOP_AIR.toPx() }

    /** جای نقطه‌ی «شما» با برچسبش زیر آن */
    private val dot = maxOf(wave, label.width / 2f).let { Rect(-it, -wave, it, gap + label.height) }

    /** همان دو نشان در نقشه‌ای که برایشان کوتاه است: پرچم بی برچسب نام، و «شما» با برچسبی که کنارش می‌نشیند */
    private val pinTight = Rect(pin.left, with(f.density) { -(POLE_ON + BADGE_ON + 2f).dp.toPx() }, pin.right, pin.bottom)
    private val dotTight = Rect(dot.left, -wave, dot.right, wave)

    /** نما برای [focus]؛ null: این نما با دو سر به این نزدیکی تمیز درنمی‌آید */
    fun shot(focus: MapFocus, pins: List<MapPin>): MapShot? {
        val free = shot(focus, pins, f.cover) ?: return null
        // چیپ گوشه فقط وقتی جا می‌خواهد که نشانی زیرش افتاده باشد
        return if (f.corner.isEmpty || marks(free).none { it.overlaps(f.corner) }) free else shot(focus, pins, maxOf(f.cover, f.corner.bottom))
    }

    private fun shot(focus: MapFocus, pins: List<MapPin>, cover: Float): MapShot? {
        /** نشان، دست‌کم با حاشیه‌ی دلخواه تا هر لبه، و زیر نوار پوشیده‌ی بالا */
        fun spot(g: Geo, r: Rect, edge: Float = f.h * EDGE_SHARE) = MapSpot(
            g, Rect(minOf(r.left - inset, -f.w * SIDE_SHARE), minOf(r.top - inset - cover, -edge), maxOf(r.right + inset, f.w * SIDE_SHARE), maxOf(r.bottom + inset, edge)),
        )
        if (focus == MapFocus.USER || sel == null) {
            val spots = if (home != null) listOf(spot(home, dot)) else pins.map { spot(it.geo, pin) }
            val view = if (spots.isEmpty()) WORLD else fitView(spots, f.w, f.h, HOME_SPAN)
            return MapShot(MapFocus.USER, view, home, home?.let { place(view, it, null, cover) } ?: Offset.Zero)
        }
        if (focus == MapFocus.LOCAL || home == null) {
            val r = with(f.density) { RADAR.dp.toPx() }
            val view = fitView(listOf(spot(sel.geo, Rect(-r, -r, r, r))), f.w, f.h, LOCAL_SPAN)
            return MapShot(MapFocus.LOCAL, view, null, Offset.Zero)
        }
        fun tall(v: MapView) = maxOf(cover - pin.translate(v.project(sel.geo, f.w, f.h)).top, cover - dot.translate(v.project(home, f.w, f.h)).top) > 0f ||
            maxOf(pin.translate(v.project(sel.geo, f.w, f.h)).bottom, dot.translate(v.project(home, f.w, f.h)).bottom) > f.h
        fun close(v: MapView): Boolean {
            val a = v.project(home, f.w, f.h)
            val b = v.project(sel.geo, f.w, f.h)
            return (b - a).getDistance() < with(f.density) { ARC_MIN.dp.toPx() } || pin.translate(b).overlaps(Rect(a, wave))
        }
        // برچسب سروری که شمالی‌تر از کاربر است بالاترین چیز نقشه است و زیر نشان‌های سربرگ می‌افتد: کمی بیشتر جا، مگر نقشه آن‌قدر کوتاه باشد که
        // خود مسیر جایش را ببازد
        val airy = if (sel.geo.lat <= home.lat) null
            else fitView(listOf(spot(home, dot), spot(sel.geo, Rect(pin.left, pin.top - air, pin.right, pin.bottom))), f.w, f.h, ROUTE_SPAN).takeUnless { tall(it) || close(it) }
        val view = airy ?: fitView(listOf(spot(home, dot), spot(sel.geo, pin)), f.w, f.h, ROUTE_SPAN)
            .let { if (tall(it)) fitView(listOf(spot(home, dotTight, 0f), spot(sel.geo, pinTight, 0f)), f.w, f.h, ROUTE_SPAN, EARTH_MORE) else it }
        if (close(view)) return null
        return MapShot(MapFocus.ROUTE, view, home, place(view, home, sel.geo, cover))
    }

    /** گوشه‌ی برچسب «شما» نسبت به نقطه‌اش: آن طرفی که خط بیرون نمی‌رود، دور از سنجاق، چیپ و هشدار */
    private fun place(view: MapView, you: Geo, to: Geo?, cover: Float): Offset {
        val at = view.project(you, f.w, f.h)
        val end = to?.let { view.project(it, f.w, f.h) }
        val leave = end?.let { arcControl(at, it, lift, arcTop(f.h, cover)) - at } ?: Offset.Zero
        val busy = listOfNotNull(end?.let { pin.translate(it) }, f.corner.takeUnless { it.isEmpty }, Rect(0f, 0f, f.w, cover).takeUnless { it.isEmpty })
        return youLabel(at, leave, Size(label.width.toFloat(), label.height.toFloat()), gap, Size(f.w, f.h), inset, busy) - at
    }

    /** جای همه‌ی نشان‌های یک نما روی صفحه */
    private fun marks(s: MapShot): List<Rect> = listOfNotNull(
        s.you?.let { s.view.project(it, f.w, f.h) }?.let { Rect(it, wave) },
        s.you?.let { s.view.project(it, f.w, f.h) }?.let { Rect(it + s.tag, Size(label.width.toFloat(), label.height.toFloat())) },
        sel?.takeIf { s.focus == MapFocus.ROUTE }?.let { pin.translate(s.view.project(it.geo, f.w, f.h)) },
        sel?.takeIf { s.focus == MapFocus.LOCAL }?.let { with(f.density) { pinRoom(0f) }.translate(s.view.project(it.geo, f.w, f.h)) },
    )

    /** قطع: سنجاق سرور کامل در قاب کاربر جا می‌شود و روی «شما»، چیپ یا هشدار نمی‌افتد */
    fun clear(s: MapShot, p: MapPin): Boolean {
        val r = pin.translate(s.view.project(p.geo, f.w, f.h))
        val inside = r.left >= inset && r.right <= f.w - inset && r.top >= f.cover + inset && r.bottom <= f.h - inset
        return inside && !r.overlaps(f.corner) && marks(s).none { it.overlaps(r) }
    }
}

/** جای کاربر و هیچ سروری معلوم نیست: همه‌ی جهان */
private val WORLD = MapView(-170.0, 190.0, 84.0, -60.0)

/** بالاترین جای کمان: زیر لبه‌ی بالای نقشه و هر چیزی که آن را پوشانده */
internal fun arcTop(h: Float, cover: Float): Float = maxOf(h * .06f, cover)

/** فاصله‌ی اضافه‌ی برچسب سرور شمالی (هلند، سوئد، …) تا بالای نقشه */
internal val TOP_AIR = 12.dp

/** کمترین خمیدگی کمان، برای کشورهای نزدیک هم */
internal val MIN_LIFT = 40.dp

// ------------------------------------------------------------------ حرکت

internal fun glide(a: Geo?, b: Geo?, t: Float): Geo? = when {
    a == null || b == null -> b ?: a
    else -> Geo(a.lat + (b.lat - a.lat) * t, a.lon + (nearLon(b.lon, a.lon) - a.lon) * t)
}

/** مقداری که با ساعت [t] از [from] به ۰ یا ۱ ([on]) می‌رسد */
private fun toward(from: Float, on: Boolean, t: Float): Float = from + ((if (on) 1f else 0f) - from) * t

/**
 * آنچه الان روی صفحه است و راه رسیدن به صحنه‌ی بعدی. دو ساعت جدا دارد: دوربین ([move]) و نشان سرورها ([show])؛ پس عوض شدن سرور یا رسیدن جای
 * دقیق‌تر آن وسط راه، دوربینی را که جایش عوض نشده از نو راه نمی‌اندازد. هر حرکت از همان جایی شروع می‌شود که الان دیده می‌شود و هیچ‌وقت نمی‌پرد.
 */
@Stable
internal class MapStage(first: MapScene, private var size: IntSize) {
    var shot by mutableStateOf(first.shot)
        private set
    var from by mutableStateOf(first.shot)
        private set

    /** راه دوربین، از ۰ ([from]) تا ۱ ([shot]) */
    var t by mutableFloatStateOf(1f)
        private set
    private var youFrom = 0f
    private var landFrom = 0f

    val view: MapView get() = from.view.lerp(shot.view, t)
    val you: Geo? get() = glide(from.you, shot.you, t)
    val tag: Offset get() = if (shot.you == null) from.tag else if (from.you == null) shot.tag else lerp(from.tag, shot.tag, t)

    /** پیدایی «شما»: در مسیر نزدیک، که جایش همان سرور است، با رسیدن دوربین محو می‌شود */
    val youSeen: Float get() = toward(youFrom, shot.you != null, t)

    /** ۱: پرچم سرور نزدیک درست روی خود زمین نشسته و مرکز رادار است؛ ۰: روی میله‌اش */
    val landed: Float get() = toward(landFrom, shot.focus == MapFocus.LOCAL, t)

    /**
     * دوربین به [next]. فقط اندازه‌ی تازه‌ی قاب، آن هم پیش از آن که صفحه جا افتاده باشد ([settled])، بی حرکت است؛ وصل، قطع، عوض شدن سرور و هشدار روی
     * نقشه همیشه نرم‌اند، حتی وسط حرکت قبلی. نما از راه کوتاه‌تر دور زمین می‌رود.
     */
    suspend fun move(next: MapShot, frame: IntSize, settled: Boolean) {
        if (next == shot && frame == size) return
        val jump = frame != size && !settled
        val seen = youSeen
        val land = landed
        val now = MapShot(shot.focus, view.near(next.view), you.takeIf { seen > 0f }, tag)
        size = frame
        shot = next
        from = if (jump) next else now
        youFrom = seen
        landFrom = land
        t = if (jump) 1f else 0f
        if (!jump) animate(0f, 1f, animationSpec = tween(if (next.focus == MapFocus.USER) CAMERA_BACK_MS else CAMERA_MS, easing = FastOutSlowInEasing)) { v, _ -> t = v }
    }

    var marks by mutableStateOf(first.marks)
        private set
    private var dotsFrom = first.marks.dots

    /** راه نشان‌ها از وضعیت قبلی به [marks]، از ۰ تا ۱ */
    private var m by mutableFloatStateOf(1f)
    private var geoFrom: Geo? = null
    private var pinFrom = 0f
    private var litFrom = 0f

    /** سنجاقی که دارد می‌رود، و پیدایی‌اش وقتی رفتنش شروع شد */
    var gone by mutableStateOf<MapPin?>(null)
        private set
    private var goneFrom = 0f

    /** پیدایی سنجاق سرور فعال و آن که می‌رود؛ یکی به همان اندازه می‌آید که دیگری می‌رود */
    val pinSeen: Float get() = toward(pinFrom, marks.shown, m)
    val goneSeen: Float get() = goneFrom * (1f - m)

    /** روشن بودن کشور سرور فعال روی خشکی، چه سنجاقش در این قاب باشد چه نه */
    val pinLit: Float get() = toward(litFrom, marks.pin != null, m)
    private var goneLitFrom = 0f
    val goneLit: Float get() = goneLitFrom * (1f - m)

    /** جای سنجاق: فقط در همان کشور جابه‌جا می‌شود (جای دقیق‌تر خروجی)، هیچ‌وقت از کشوری به کشور دیگر سر نمی‌خورد */
    val pinGeo: Geo? get() = marks.pin?.let { glide(geoFrom, it.geo, m) }

    val dots: List<Geo> get() = if (m >= 1f || dotsFrom == marks.dots) marks.dots else (marks.dots + dotsFrom).distinct()

    fun dotSeen(p: Geo): Float = if (m >= 1f) 1f else toward(if (p in dotsFrom) 1f else 0f, p in marks.dots, m)

    /** نشان سرورها به [next]: سرور تازه سر جای خودش پیدا و قبلی سر جای خودش محو می‌شود */
    suspend fun show(next: MapMarks) {
        if (next == marks) return
        val seen = pinSeen
        val lit = pinLit
        val leaving = goneSeen
        val leavingLit = goneLit
        val at = pinGeo
        val swap = next.pin?.iso != marks.pin?.iso
        if (swap) gone = at?.let { marks.pin?.copy(geo = it) }
        goneFrom = if (swap) seen else leaving
        goneLitFrom = if (swap) lit else leavingLit
        pinFrom = if (swap) 0f else seen
        litFrom = if (swap) 0f else lit
        geoFrom = if (swap) null else at
        dotsFrom = marks.dots
        marks = next
        m = 0f
        animate(0f, 1f, animationSpec = tween(PIN_MS, easing = FastOutSlowInEasing)) { v, _ -> m = v }
    }
}
