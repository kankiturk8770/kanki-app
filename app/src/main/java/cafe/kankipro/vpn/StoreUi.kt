package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// فروشگاه (پلن‌ها، Tonkeeper، خرید تومانی از راه ربات) و انتخاب سرور با همان پروتکل فعال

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

/**
 * ۱.۴۷: پنجره‌ی وسط صفحه برای فروشگاه دو مرحله‌ای: دقیقاً وسط عمودی و افقی، دور از نوار سیستم (safe drawing) و پشتش
 * پرده‌ی تیره که لوگوی K پس‌زمینه را می‌پوشاند. سربرگ ثابت (بازگشت اختیاری، عنوان، ✕)، میانه‌ی اسکرول‌شونده و پایین
 * ثابت (دکمه‌ی اصلی همیشه دیده می‌شود، حتی روی گوشی کوتاه). لمس پرده یا ✕ می‌بندد.
 */
@Composable
fun KDialog(
    visible: Boolean,
    title: String,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mc = K.Gold
    AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(
            Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xE602060A), Color(0xF5000000))))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
    }
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = D.PagePad, vertical = D.S6),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible,
            enter = scaleIn(tween(240), initialScale = .94f) + fadeIn(tween(220)),
            exit = scaleOut(tween(180), targetScale = .96f) + fadeOut(tween(160)),
        ) {
            val shape = RoundedCornerShape(D.RX)
            Column(
                Modifier.widthIn(max = 440.dp).fillMaxWidth()
                    .testTag("kdialog")
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.Black, .22f).copy(alpha = .98f), lerp(K.BgMid, Color.Black, .55f).copy(alpha = .99f))))
                    .border(1.dp, Brush.verticalGradient(listOf(mc.copy(alpha = .55f), mc.copy(alpha = .16f), Color.White.copy(alpha = .06f))), shape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .padding(start = D.S4, end = D.S4, top = D.S3, bottom = D.S4),
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        val pill = RoundedCornerShape(50)
                        Row(
                            Modifier.clip(pill).background(Color.White.copy(alpha = .05f)).border(1.dp, mc.copy(alpha = .3f), pill)
                                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onBack)
                                .padding(horizontal = D.S3, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // پیکان «برگشت» رو به شروع متن: در فارسی به راست، در انگلیسی به چپ
                            T(if (LangState.en) "‹" else "›", size = 16.sp, color = mc, weight = FontWeight.Black, maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            T("بازگشت", size = 13.sp, color = mc, weight = FontWeight.Bold, maxLines = 1)
                        }
                        Spacer(Modifier.width(D.S2))
                    }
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
                if (footer != null) {
                    Spacer(Modifier.height(D.S3))
                    Column(Modifier.fillMaxWidth().testTag("kdialog-footer")) { footer() }
                }
            }
        }
    }
}

/**
 * «50 گیگ · 30 روز · 1 کاربر» با رقم لاتین (۱.۴۷: رقم فارسی کنار «·» مثل «۱۰» خوانده می‌شد چون صفر فارسی هم نقطه است)
 */
fun planLine(p: AppApi.Plan): String {
    val gb = if (p.gb % 1.0 == 0.0) p.gb.toLong().toString() else p.gb.toString()
    return if (LangState.en) "$gb GB · ${p.days} days · ${p.users} ${if (p.users == 1) "user" else "users"}"
    else "$gb گیگ · ${p.days} روز · ${p.users} کاربر"
}

/**
 * فروشگاه دو مرحله‌ای (۱.۴۷) در پنجره‌ی وسط صفحه:
 * ۱) «خرید اشتراک»: پلن‌ها (با برچسب پرفروش / ویژه)، کد تخفیف اختیاری و «ادامه و انتخاب روش پرداخت»؛
 * ۲) «انتخاب روش پرداخت»: کارت قیمت لحظه‌ای از پنل (پلن و مبلغ تومانی، نرخ دلار، نرخ TON، مبلغ TON برجسته) و دو کارت
 *    پرداخت: Tonkeeper (فعال‌سازی خودکار) و تومانی از راه ربات تلگرام. سفارش TON در انتظار همین‌جا پیگیری می‌شود.
 */
@Composable
fun StoreSheet(state: AppState) {
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    var pick by remember { mutableStateOf<Long?>(null) }
    var discount by remember { mutableStateOf("") }
    val cat = state.catalog
    val sel = cat?.plans?.let { ps -> ps.firstOrNull { it.id == pick } ?: ps.firstOrNull() }
    val step2 = state.storeStep == 2
    KDialog(
        state.storeOpen,
        if (step2) "انتخاب روش پرداخت" else if (state.storeRenew) "تمدید اشتراک" else "خرید اشتراک",
        onClose = { state.storeOpen = false },
        onBack = if (step2) ({ state.storeBack() }) else null,
        footer = if (!step2 && sel != null) ({
            GoldButton("ادامه و انتخاب روش پرداخت", Modifier.fillMaxWidth()) { state.storeNext(sel, discount) }
        }) else null,
    ) {
        if (!step2) {
            if (state.loggedIn) {
                Segmented(
                    listOf(SegItem("renew", "تمدید اشتراک فعلی"), SegItem("new", "اشتراک تازه")),
                    if (state.storeRenew) "renew" else "new",
                    enabled = state.tonOrder == null,
                    onSelect = { state.storeRenew = it == "renew" },
                )
                Spacer(Modifier.height(D.S3))
            }
            val offer = state.offer?.takeIf { it.activeAt(System.currentTimeMillis()) }
            if (offer != null && cat != null) {
                OfferRibbon(offer)
                Spacer(Modifier.height(D.S3))
            }
            when {
                cat == null && state.storeBusy -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) }
                cat == null -> {
                    T(state.storeMsg ?: "فهرست پلن‌ها دریافت نشد.", size = 13.sp, color = K.Red)
                    Spacer(Modifier.height(D.S2))
                    LineButton("تلاش دوباره", Modifier.fillMaxWidth()) { state.loadCatalog() }
                }
                sel == null -> T("فعلاً پلنی برای فروش نیست.", size = 13.sp, color = K.Sub)
                else -> {
                    cat.plans.forEach { p -> PlanRow(p, p.id == sel.id, enabled = state.tonOrder == null, offerToman = offer?.prices?.get(p.id)) { pick = p.id } }
                    Spacer(Modifier.height(D.S1))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = discount,
                            onValueChange = { v -> discount = v.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(32) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = state.tonOrder == null,
                            placeholder = { T("کد تخفیف (اختیاری)", size = 13.sp, color = K.Sub, weight = FontWeight.Normal) },
                            textStyle = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = K.Text),
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = K.Gold.copy(alpha = .8f), unfocusedBorderColor = K.Gold.copy(alpha = .25f),
                                focusedContainerColor = Color(0x33000000), unfocusedContainerColor = Color(0x33000000), cursorColor = K.Gold,
                            ),
                        )
                    }
                }
            }
        } else {
            val plan = state.storePlan ?: sel
            val order = state.tonOrder
            if (order != null) {
                TonWaiting(order, state.tonWalletMissing, state.payChecking, onCopy = { clip.setText(AnnotatedString(it)); state.toast = "کپی شد" },
                    onCheck = { state.checkPayment() }) {
                    state.openTonWallet(order.uri)
                }
            } else if (plan != null && cat != null) {
                QuoteCard(plan, state.quote, state.quoteBusy, state.quoteMsg) { state.loadQuote() }
                Spacer(Modifier.height(D.S3))
                if (cat.tonEnabled && state.quote?.tonEnabled != false) {
                    PayOption("پرداخت با Tonkeeper", primary = true, busy = state.storeBusy) {
                        state.payTon(plan, state.storeDiscount)
                    }
                } else {
                    T("پرداخت با TON فعلاً فعال نیست.", size = 12.sp, color = K.Warn)
                }
                if (cat.bot.isNotEmpty() && cat.tomanEnabled) {
                    Spacer(Modifier.height(D.S2))
                    PayOption("پرداخت تومانی (ربات تلگرام)", primary = false, busy = state.storeBusy) { state.payToman(plan) }
                }
                Spacer(Modifier.height(D.S3))
                T("پرداخت TON آنی است · پرداخت ریالی فعلاً از طریق ربات تلگرام انجام می‌شود.", size = 11.sp, color = K.Sub,
                    weight = FontWeight.Normal, modifier = Modifier.fillMaxWidth().padding(horizontal = D.S2))
            }
        }
        state.storeMsg?.let {
            Spacer(Modifier.height(D.S2))
            T(it, size = 13.sp, color = K.Red)
        }
    }
}

/**
 * کارت قیمت مرحله‌ی ۲، از پاسخ فقط‌خواندنی quote پنل: پلن و مبلغ تومانی، نرخ لحظه‌ای دلار و تون‌کوین و مبلغ قابل پرداخت با TON
 * (برجسته). همه‌ی اعداد لاتین؛ هر نرخی که نیامد پنهان. در حال خواندن: چرخنده؛ خطا: پیام و «تلاش دوباره».
 */
@Composable
private fun QuoteCard(plan: AppApi.Plan, q: AppApi.Quote?, busy: Boolean, msg: String?, onRetry: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Color.Black.copy(alpha = .28f)).border(1.dp, K.Gold.copy(alpha = .28f), shape)
            .padding(horizontal = D.S3, vertical = D.S3),
    ) {
        T("پلن انتخابی", size = 11.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T(planLine(plan), size = 14.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(D.S2))
            T(asciiToman(q?.amountToman ?: plan.toman), size = 14.sp, color = K.Gold, weight = FontWeight.Black, maxLines = 1)
        }
        if (q != null && q.discountPct > 0) T(trf("تخفیف %d٪ اعمال شد", q.discountPct), size = 11.sp, color = K.Gold, weight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.height(D.S2))
        Box(Modifier.fillMaxWidth().height(1.dp).background(K.Gold.copy(alpha = .14f)))
        Spacer(Modifier.height(D.S2))
        when {
            q != null -> {
                q.usdTomanRate?.let { RateRow("نرخ لحظه‌ای دلار", asciiToman(it), ltr = false) }
                q.tonUsdRate?.let { RateRow("نرخ لحظه‌ای تون‌کوین", "1 TON = $" + tonUsdText(it), ltr = true) }
                q.tonAmount?.let { ton ->
                    Spacer(Modifier.height(D.S2))
                    val hl = RoundedCornerShape(D.RS)
                    Row(
                        Modifier.fillMaxWidth().clip(hl).background(K.Gold.copy(alpha = .10f)).border(1.dp, K.Gold.copy(alpha = .5f), hl)
                            .padding(horizontal = D.S3, vertical = D.S2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        T("مبلغ قابل پرداخت با TON", size = 12.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 2, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(D.S2))
                        Column(horizontalAlignment = Alignment.End) {
                            T("$ton TON", size = 19.sp, color = K.Gold, weight = FontWeight.Black, font = Poppins, ltr = true, maxLines = 1)
                            q.usdAmount?.let { T("~ $" + usdText(it), size = 11.sp, color = K.Sub, weight = FontWeight.SemiBold, font = Poppins, ltr = true, maxLines = 1) }
                        }
                    }
                }
            }
            msg != null && !busy -> {
                T(msg.ifBlank { "نرخ لحظه‌ای دریافت نشد." }, size = 12.sp, color = K.Red)
                Spacer(Modifier.height(D.S2))
                LineButton("تلاش دوباره", Modifier.fillMaxWidth(), onClick = onRetry)
            }
            else -> Row(Modifier.fillMaxWidth().heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Spinner(18.dp)
                Spacer(Modifier.width(D.S2))
                T("در حال دریافت نرخ لحظه‌ای…", size = 12.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

/**
 * «270,000 تومان» با رقم لاتین در هر دو زبان (پلن‌ها، کارت قیمت و نرخ‌ها). در فارسی با علامت راست‌به‌چپ (RLM) شروع می‌شود
 * تا عدد همیشه سمت راست «تومان» بنشیند، حتی وقتی متن با رقم شروع شده است.
 */
fun asciiToman(v: Long): String = if (LangState.en) tomanRateText(v) + " Toman" else "\u200F" + tomanRateText(v) + " تومان"

@Composable
private fun RateRow(label: String, value: String, ltr: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, size = 12.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(D.S2))
        T(value, size = 13.sp, color = K.Text, weight = FontWeight.Bold, font = if (ltr) Poppins else Vazir, ltr = ltr, maxLines = 1)
    }
}

/** ۱.۴۷: نوار باریک تخفیف بالای پلن‌ها: «🎁 ۱۵٪ تخفیف ویژه‌ی شما روی همه‌ی پلن‌ها» و زمان باقی‌مانده */
@Composable
private fun OfferRibbon(o: AppApi.Offer) {
    val shape = RoundedCornerShape(D.RS)
    val hours = ((o.until * 1000 - System.currentTimeMillis() + 3_599_999L) / 3_600_000L).coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.horizontalGradient(listOf(K.Gold.copy(alpha = .16f), K.Gold.copy(alpha = .05f))))
            .border(1.dp, K.Gold.copy(alpha = .45f), shape)
            .padding(horizontal = D.S3, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("🎁", size = 18.sp, maxLines = 1)
        Spacer(Modifier.width(D.S2))
        Column(Modifier.weight(1f)) {
            T(trf("%d٪ تخفیف ویژه‌ی شما روی همه‌ی پلن‌ها", o.pct), size = 13.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
            T(if (hours <= 48) trf("فقط تا %d ساعت دیگه", hours.toInt()) else trf("فقط تا %d روز دیگه", ((hours + 23) / 24).toInt()),
                size = 11.sp, color = K.Gold, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** یک دکمه‌ی روش پرداخت، یک‌خطی و بی زیرعنوان: اصلی (سبز پر، Tonkeeper) یا دوم (شیشه‌ی تیره، ربات) */
@Composable
private fun PayOption(title: String, primary: Boolean, busy: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RL)
    val base = Modifier.fillMaxWidth().height(D.BtnH + 4.dp)
    Box(
        (if (primary) base.goldFill(shape, enabled = !busy) else base.goldGlass(shape))
            .pressable(enabled = !busy, onClick = onClick)
            .padding(horizontal = D.S4),
        contentAlignment = Alignment.Center,
    ) {
        T(if (busy) "لطفاً صبر کنید…" else title, size = 15.sp, color = if (primary) K.OnGold else K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
    }
}

@Composable
private fun PlanRow(p: AppApi.Plan, selected: Boolean, enabled: Boolean, offerToman: Long? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    val c = if (selected) K.Gold else K.Gold.copy(alpha = .25f)
    Row(
        Modifier.fillMaxWidth().padding(bottom = D.S2).heightIn(min = 58.dp).clip(shape)
            .background(if (selected) K.Gold.copy(alpha = .10f) else Color.Black.copy(alpha = .25f))
            .border(if (selected) 1.5.dp else 1.dp, c, shape)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .padding(horizontal = D.S3, vertical = D.S2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).clip(CircleShape).border(2.dp, if (selected) K.Gold else K.Sub, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(K.Gold))
        }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(planLine(p), size = 14.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
            if (p.badge.isNotBlank()) T(p.badge, size = 11.sp, color = K.Gold, weight = FontWeight.Bold, maxLines = 1)
        }
        Spacer(Modifier.width(D.S2))
        if (offerToman != null) {
            // ۱.۴۷: قیمت اصلی خط‌خورده بالای قیمت با تخفیف
            Column(horizontalAlignment = Alignment.End) {
                androidx.compose.material3.Text(
                    asciiToman(p.toman), maxLines = 1,
                    style = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 11.sp, color = K.Sub,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough),
                )
                T(asciiToman(offerToman), size = 13.sp, color = K.Gold, weight = FontWeight.Black, maxLines = 1)
            }
        } else {
            T(asciiToman(p.toman), size = 13.sp, color = if (selected) K.Gold else K.Text, weight = FontWeight.Black, maxLines = 1)
        }
    }
}

/** «1.50» از 1.5: همیشه دو رقم اعشار، رقم لاتین (Locale.US) */
fun usdText(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)

/** «98,765»: عدد صحیح با ویرگول هزارگان، رقم لاتین */
fun tomanRateText(v: Long): String = String.format(java.util.Locale.US, "%,d", v)

/** نرخ TON به دلار تا سه رقم اعشار بی صفر اضافه: 2.0 → «2»، 3.457 → «3.457»، 1.5 → «1.50» (اعشاری دست‌کم دو رقم) */
fun tonUsdText(v: Double): String {
    val s = String.format(java.util.Locale.US, "%.3f", v).trimEnd('0')
    if (s.endsWith(".")) return s.dropLast(1)
    return if (s.substringAfter('.').length == 1) s + "0" else s
}

/** LRI … PDI: عدد لاتین داخل جمله‌ی فارسی جابه‌جا نمی‌شود («$3.457» نه «3.457$») */
private fun ltrIso(s: String) = "\u2066$s\u2069"

/**
 * خط کوچک نرخ‌ها، فقط از نرخ‌هایی که پنل برای همین سفارش فرستاد: «دلار 98,765 ت · تون‌کوین $3.457» (همه رقم لاتین) /
 * «USD 98,765 T · TON $3.457». null اگر یکی از دو نرخ نیامده (خط پنهان می‌شود).
 */
fun rateLine(r: AppApi.OrderRates?): String? {
    if (r == null || !r.hasRateLine) return null
    val usd = tomanRateText(r.usdTomanRate ?: return null)
    val ton = "$" + tonUsdText(r.tonUsdRate ?: return null)
    return if (LangState.en) "USD $usd T · TON $ton" else "دلار ${ltrIso(usd)} ت · تون‌کوین ${ltrIso(ton)}"
}

/** خلاصه‌ی فشرده‌ی مبلغ: «0.367 TON» با «(~ $1.27)» و زیرش خط نرخ‌ها (هر بخش که پنل نفرستاد پنهان) */
@Composable
private fun TonSummary(o: AppApi.TonOrder) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(K.Gold.copy(alpha = .07f)).border(1.dp, K.Gold.copy(alpha = .35f), shape)
            .padding(horizontal = D.S3, vertical = D.S2),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(o.tonAmount + " TON", size = 20.sp, color = K.Text, weight = FontWeight.Black, font = Poppins, ltr = true, maxLines = 1)
                o.rates?.usdAmount?.let { usd ->
                    Spacer(Modifier.width(D.S2))
                    val pill = RoundedCornerShape(50)
                    Box(Modifier.clip(pill).background(K.Gold.copy(alpha = .10f)).border(1.dp, K.Gold.copy(alpha = .45f), pill).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        T("(~ $" + usdText(usd) + ")", size = 12.sp, color = K.Gold, weight = FontWeight.SemiBold, font = Poppins, ltr = true, maxLines = 1)
                    }
                }
            }
        }
        rateLine(o.rates)?.let {
            Spacer(Modifier.height(4.dp))
            T(it, size = 11.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1, fit = true)
        }
    }
}

/**
 * سفارش TON در انتظار تأیید روی شبکه: خلاصه‌ی مبلغ و نرخ‌ها، «باز کردن Tonkeeper»، «بررسی وضعیت پرداخت» و زیرشان QR و کپی برای
 * پرداخت از دستگاه دیگر (اگر Tonkeeper نصب نیست باز از اول). تأیید فقط از خود پنل می‌آید.
 */
@Composable
private fun TonWaiting(o: AppApi.TonOrder, walletMissing: Boolean, checking: Boolean, onCopy: (String) -> Unit, onCheck: () -> Unit, onOpen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spinner(18.dp)
        Spacer(Modifier.width(D.S2))
        T("در انتظار تأیید تراکنش روی شبکه TON…", size = 13.sp, color = K.Text, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(D.S2))
    TonSummary(o)
    Spacer(Modifier.height(D.S2))
    LineButton("باز کردن Tonkeeper", Modifier.fillMaxWidth(), onClick = onOpen)
    Spacer(Modifier.height(D.S2))
    LineButton(if (checking) "در حال بررسی…" else "بررسی وضعیت پرداخت", Modifier.fillMaxWidth(), color = K.Sub, onClick = onCheck)
    var other by remember(o.orderId) { mutableStateOf(walletMissing) }
    LaunchedEffect(walletMissing) { if (walletMissing) other = true }
    Row(
        Modifier.fillMaxWidth().padding(top = D.S2).clip(RoundedCornerShape(10.dp)).clickable { other = !other }.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        T("پرداخت از دستگاه دیگر (QR / کپی)", size = 12.sp, color = K.Gold, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        T(if (other) "▴" else "▾", size = 12.sp, color = K.Gold, maxLines = 1)
    }
    if (other) {
        // the QR is drawn off the main thread (480 px of modules), then shown
        val qrState = produceState<ImageBitmap?>(null, o.uri) { value = withContext(Dispatchers.Default) { qrBitmap(o.uri, 480) } }
        val qr = qrState.value
        if (qr != null) Box(Modifier.fillMaxWidth().padding(vertical = D.S2), contentAlignment = Alignment.Center) {
            Image(qr, contentDescription = tr("QR پرداخت TON"), filterQuality = FilterQuality.None,
                modifier = Modifier.size(168.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp))
        }
        CopyRow("آدرس کیف پول", o.wallet, onCopy)
        CopyRow("مبلغ دقیق", o.tonAmount + " TON", onCopy, copyValue = o.tonAmount)
        CopyRow("کامنت (memo)", o.memo, onCopy)
    }
}

@Composable
private fun CopyRow(label: String, value: String, onCopy: (String) -> Unit, copyValue: String = value) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(shape).background(Color.Black.copy(alpha = .3f))
            .clickable(onClickLabel = tr("کپی")) { onCopy(copyValue) }.padding(horizontal = D.S3, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(label, size = 11.sp, color = K.Sub, weight = FontWeight.Bold)
            T(value, size = 12.sp, color = K.Text, font = Poppins, ltr = true, maxLines = 2)
        }
        Spacer(Modifier.width(D.S2))
        T("کپی", size = 12.sp, color = K.Gold, weight = FontWeight.Black)
    }
}

/** QR یک متن (خطای کم، حاشیه‌ی ۱)، null اگر ساخته نشد */
fun qrBitmap(text: String, px: Int): ImageBitmap? = try {
    val hints = mapOf(com.google.zxing.EncodeHintType.MARGIN to 1, com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8")
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, px, px, hints)
    val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    android.graphics.Bitmap.createBitmap(pixels, m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
} catch (e: com.google.zxing.WriterException) {
    // too long for a QR: the copy rows below stay
    android.util.Log.w("KankiStore", "qr: ${e.javaClass.simpleName}")
    null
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
