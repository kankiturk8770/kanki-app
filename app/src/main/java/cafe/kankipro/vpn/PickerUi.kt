package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// پاپ‌آپ پایین صفحه و انتخاب سرور با همان پروتکل فعال (۱.۵۳: فروشگاه داخل برنامه حذف شد؛ خرید و تمدید در ربات)

/**
 * پاپ‌آپ پایین صفحه با همان شیشه‌ی تیره‌ی پاپ‌آپ‌های گیمینگ و ضد فیلتر: سربرگ یک‌خطی (عنوان و ✕)، محتوای اسکرول‌شونده،
 * ارتفاع حداکثر ۷۸٪ صفحه. لمس بیرون یا ✕ می‌بندد.
 */
@Composable
fun KSheet(visible: Boolean, title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val mc = K.Gold
    AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(
            Modifier.fillMaxSize().background(Color(0x99000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
    }
    val maxH = (LocalConfiguration.current.screenHeightDp * .78f).dp
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically(tween(280)) { it / 3 } + fadeIn(tween(240)),
            exit = slideOutVertically(tween(220)) { it / 3 } + fadeOut(tween(180)),
        ) {
            val shape = RoundedCornerShape(24.dp)
            Column(
                Modifier.fillMaxWidth().heightIn(max = maxH)
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.Black, .25f).copy(alpha = .97f), lerp(K.BgMid, Color.Black, .55f).copy(alpha = .98f))))
                    .border(1.dp, Brush.verticalGradient(listOf(mc.copy(alpha = .55f), mc.copy(alpha = .18f), Color.White.copy(alpha = .06f))), shape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .padding(start = D.S4, end = D.S4, top = D.S3, bottom = D.S3),
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(title, size = 17.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(D.S2))
                    RoundIcon(D.IconBox, K.Sub, onClick = onClose) {
                        Canvas(Modifier.size(13.dp)) {
                            val w = size.width
                            drawLine(K.Text, Offset(0f, 0f), Offset(w, w), w * .17f, StrokeCap.Round)
                            drawLine(K.Text, Offset(w, 0f), Offset(0f, w), w * .17f, StrokeCap.Round)
                        }
                    }
                }
                Spacer(Modifier.height(D.S2))
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) { content() }
            }
        }
    }
}

/** کارت «سرور انتخابی» ← کشورهایی که پروتکل فعال را دارند؛ لمس یکی = همان پروتکل روی آن سرور */
@Composable
fun ServerPickerSheet(state: AppState) {
    if (!state.pickerOpen && state.account == null) return
    val rows = if (state.pickerOpen) state.pickerRows() else emptyList()
    KSheet(state.pickerOpen, trf("سرورهای %s", protoTitle(state.pickerProto.ifEmpty { state.proto })), onClose = { state.pickerOpen = false }) {
        if (rows.isEmpty()) T("سرور دیگری با این پروتکل نیست.", size = 13.sp, color = K.Sub)
        rows.forEach { (n, p) ->
            val iso = state.isoOfNode(n)
            val cur = n == state.node || (state.vstate == VState.OFF && n == state.filterProto)
            val ping = state.protoPing(n, p)
            val shape = RoundedCornerShape(D.RM)
            Row(
                Modifier.fillMaxWidth().padding(bottom = D.S2).heightIn(min = 54.dp).clip(shape)
                    .background(if (cur) K.Gold.copy(alpha = .10f) else Color.Black.copy(alpha = .25f))
                    .border(1.dp, if (cur) K.Gold else K.Gold.copy(alpha = .2f), shape)
                    .clickable(enabled = state.vstate != VState.CONNECTING && state.vstate != VState.DISCONNECTING) { state.pickServer(n, p) }
                    .padding(horizontal = D.S3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlagBadge(flagEmoji(iso) ?: "🌐", 30.dp)
                Spacer(Modifier.width(D.S3))
                Column(Modifier.weight(1f)) {
                    T(state.placeName(n), size = 14.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
                    T(listOfNotNull(protoLabel(p), state.xrayKind(n, p)).joinToString(" · "), size = 11.sp, color = K.Sub, maxLines = 1, fit = true)
                }
                // راه کانفیگ با همان برچسب رنگی فهرست ضد فیلتر
                val tun = state.cfgSide(n, p) == "tunnel"
                SideTag(if (tun) "تانل" else "مستقیم", if (tun) K.Gold2 else K.Gold)
                Spacer(Modifier.width(D.S2))
                if (ping != null && ping > 0) T(faDigits(ping.toString()) + " ms", size = 12.sp, color = K.Sub, maxLines = 1)
                else if (ping != null && ping < 0) T("—", size = 12.sp, color = K.Sub)
            }
        }
    }
}
