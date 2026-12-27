package cafe.kankipro.vpn

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay

// وضعیت اتصال، آن‌طور که خانه نشان می‌دهد. خود اتصال (AppState.vstate) هیچ‌وقت منتظر این لایه نمی‌ماند

/** خط بین شما و سرور روی نقشه: نیست، در حال وصل شدن (خط‌چین محو)، زنده (نور در حال حرکت) */
enum class RouteMode { NONE, PENDING, LIVE }

/**
 * تنها وضعیتی که همه‌ی خانه از رویش کشیده می‌شود: دکمه‌ی اتصال، دو حالت، کپسول بالا، نقشه، کارت سرور ([pill]) و پینگ و سرعت ([live]). از
 * [VState] می‌آید ([nextConn])، ولی هر کدام دست‌کم [leastMs] میلی‌ثانیه می‌ماند، تا گذری که در چند میلی‌ثانیه تمام شده هم دیده شود نه بپرد.
 */
enum class UiConnState(val pill: String, val route: RouteMode, val live: Boolean, val leastMs: Long) {
    Disconnected("آماده", RouteMode.NONE, false, 0),
    Connecting("در حال اتصال", RouteMode.PENDING, false, 300),
    Connected("اتصال پایدار", RouteMode.LIVE, true, 0),
    Disconnecting("در حال قطع", RouteMode.NONE, false, 280);

    /** وسط گذر: حالت و سرور عوض نمی‌شوند */
    val busy: Boolean get() = this == Connecting || this == Disconnecting

    companion object {
        fun of(s: VState): UiConnState = when (s) {
            VState.OFF -> Disconnected
            VState.CONNECTING -> Connecting
            VState.ON -> Connected
            VState.DISCONNECTING -> Disconnecting
        }
    }
}

/** جان گرفتن همه‌ی نورهای خانه با اتصال، و آرام شدنشان با قطع */
private const val LIGHT_UP_MS = 450
private const val LIGHT_DOWN_MS = 340

/** گذر نورها رو به روشن شدن ([up]) یا آرام شدن، بی هیچ فنر و برگشتی: هیچ نوری حتی یک لحظه از اندازه‌ی خودش بیرون نمی‌زند */
internal fun <T> lights(up: Boolean): TweenSpec<T> = tween(if (up) LIGHT_UP_MS else LIGHT_DOWN_MS, easing = FastOutSlowInEasing)

internal fun <T> UiConnState.lights(): TweenSpec<T> = lights(up = this == UiConnState.Connecting || this == UiConnState.Connected)

/**
 * وضعیت بعدی صفحه وقتی [shown] روی آن است و اتصال واقعی [real] شده. [ripe]: کمترین زمان [shown] گذشته. شروع هر اتصال و هر قطع همان لحظه دیده
 * می‌شود؛ فقط پایانشان منتظر آن زمان می‌ماند. قطعی که وسطش دیده نشده (وصل، و یک‌باره خاموش) هم از «در حال قطع» رد می‌شود.
 */
internal fun nextConn(shown: UiConnState, ripe: Boolean, real: VState): UiConnState = when (real) {
    VState.CONNECTING -> UiConnState.Connecting
    VState.DISCONNECTING -> UiConnState.Disconnecting
    VState.ON -> if (shown == UiConnState.Connecting && !ripe) shown else UiConnState.Connected
    VState.OFF -> if (shown == UiConnState.Connected || shown == UiConnState.Disconnecting && !ripe) UiConnState.Disconnecting else UiConnState.Disconnected
}

/** وضعیت روی صفحه و چندمین وضعیت بودنش ([turn])؛ [ripe] آخرین نوبتی است که کمترین زمانش گذشته */
private class ConnTurn(var shown: UiConnState) {
    var turn = 0
    val ripe = mutableIntStateOf(0)

    fun follow(real: VState): UiConnState {
        val next = nextConn(shown, ripe.intValue == turn, real)
        if (next != shown) { shown = next; turn++ }
        return next
    }
}

/** [UiConnState] همین لحظه، در همان فریمی که [vstate] عوض شده. اولین بار (باز شدن برنامه روی تونلی که وصل است) بی هیچ انتظاری */
@Composable
internal fun rememberUiConn(vstate: VState): UiConnState {
    val c = remember { ConnTurn(UiConnState.of(vstate)) }
    val now = c.follow(vstate)
    LaunchedEffect(c.turn) {
        if (now.leastMs == 0L) return@LaunchedEffect
        val turn = c.turn
        delay(now.leastMs)
        c.ripe.intValue = turn
    }
    return now
}

/**
 * داده‌ی خانه برای وضعیتی که روی صفحه است ([conn])، نه وضعیتی که اتصال زودتر به آن رسیده. تا پایان «در حال اتصال» هنوز همان سرور انتخابی و کشور
 * خود کاربر است، و تا پیدا شدن سرور ([HomeUi.searching]) نقشه هیچ مقصدی ندارد. تا پایان «در حال قطع» هم همان سرور و سنجاقی است که وصل بود ([last]: آنچه
 * فریم قبل نشان داده شد)، ولی کپسول بالا از همان فریم اول جای خود کاربر را می‌گوید: IP خروجی با شروع قطع دیگر مال او نیست.
 */
internal fun HomeUi.shownAs(conn: UiConnState, last: HomeUi): HomeUi = when (conn) {
    UiConnState.Connecting -> copy(server = null, exitIso = null, pins = if (searching) pins.map { it.copy(selected = false) } else pins)
    UiConnState.Disconnecting -> copy(server = server ?: last.server, exitIso = null, pins = last.pins)
    else -> this
}

@Composable
internal fun rememberShown(ui: HomeUi, conn: UiConnState): HomeUi {
    val last = remember { arrayOf(ui) }
    return ui.shownAs(conn, last[0]).also { last[0] = it }
}
