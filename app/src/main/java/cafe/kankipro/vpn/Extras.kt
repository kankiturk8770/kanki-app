package cafe.kankipro.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap

// ------------------------------------------------------------------ آخرین کانفیگ وصل‌شده (برای دکمه‌ی منوی کشویی)

object LastConfig {
    private fun prefs(ctx: Context) = SecurePrefs.get(ctx)
    /** [cfg]: the server's own config; what the user chose goes on it at every connect ([TunnelChoices]) */
    fun save(ctx: Context, cfg: String, title: String, mode: KMode, proto: String = protoOf(cfg)) {
        prefs(ctx).edit { putString("lastcfg", cfg).putString("lasttitle", title).putString("lastmode", mode.key).putString("lastproto", proto) }
    }
    fun cfg(ctx: Context) = prefs(ctx).getString("lastcfg", null)

    /** this config runs behind the gaming gate (only the games have internet) */
    fun gated(cfg: String): Boolean = cfg.lineSequence().any { it.trim().startsWith("GameOnly", ignoreCase = true) }

    /** the mode it was connected in; a config saved before 1.55 tells it only by its gate */
    fun mode(ctx: Context): KMode {
        val p = prefs(ctx)
        return p.getString("lastmode", null)?.let { KMode.of(it) } ?: if (gated(cfg(ctx).orEmpty())) KMode.GAME else KMode.FILTER
    }

    /** its protocol; a config saved before 1.57.1 tells it by its own text */
    fun proto(ctx: Context): String = prefs(ctx).getString("lastproto", null)?.takeIf { it in APP_PROTOS } ?: protoOf(cfg(ctx).orEmpty())

    fun protoOf(cfg: String): String = when {
        !HyEngine.isWg(cfg) -> if (XrayCfg.isXray(cfg)) "xray" else "hysteria2"
        WgConf.isAmnezia(cfg) -> "amneziawg"
        else -> "wireguard"
    }

    /** a config of the retired DNS mode (before 1.54) is dropped: the tile and Always-on would bring up a dead tunnel */
    fun dropRetired(ctx: Context) { if (retired(cfg(ctx))) clear(ctx) }
    fun retired(cfg: String?): Boolean = cfg != null && cfg.lineSequence().any { it.trim().equals("[KankiDNS]", ignoreCase = true) }
    fun title(ctx: Context) = prefs(ctx).getString("lasttitle", "Kanki VPN") ?: "Kanki VPN"

    /** با خروج از حساب پاک می‌شود (کانفیگ شامل کلید خصوصی است) */
    fun clear(ctx: Context) {
        prefs(ctx).edit { remove("lastcfg").remove("lasttitle").remove("lastmode").remove("lastproto") }
    }
}

// ------------------------------------------------------------------ نوتیفیکیشن ثابت

object KankiNotif {
    private const val CH = "kanki_status"
    const val ID = 7301

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "Kanki VPN", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false); description = "وضعیت اتصال"
                }
            )
        }
    }

    fun show(ctx: Context, title: String, text: String) {
        // Android 13+: without the notification permission nothing is shown (the VPN still runs; the service's own notice stays)
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val n = build(ctx, title, text)
        runCatching { NotificationManagerCompat.from(ctx).notify(ID, n) }
            .onFailure { android.util.Log.w("KankiNotif", "notify: ${it.javaClass.simpleName}") }
    }

    /** the status notification (also the VPN service's foreground notification, same [ID]) */
    fun build(ctx: Context, title: String, text: String): android.app.Notification {
        channel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, KankiActionReceiver::class.java).setAction(KankiActionReceiver.STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, tr("قطع اتصال"), stop)
            .addAction(0, tr("تغییر سرور"), open)
            .build()
        return n
    }

    fun hide(ctx: Context) { runCatching { NotificationManagerCompat.from(ctx).cancel(ID) } }
}

/** دکمه‌ی «قطع اتصال» داخل نوتیفیکیشن */
class KankiActionReceiver : BroadcastReceiver() {
    companion object { const val STOP = "cafe.kankipro.vpn.STOP" }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != STOP) return
        // the user's own Disconnect: wantOn is cleared too, so the auto-reconnect never brings the tunnel back
        val r = goAsync()
        AppState.from(ctx).userDisconnect().invokeOnCompletion { r.finish() }
    }
}

// ------------------------------------------------------------------ دکمه‌ی منوی کشویی اندروید

class KankiTileService : TileService() {
    companion object {
        /** asks the system to redraw the tile (it calls onStartListening on the main thread); safe from any thread */
        fun requestRefresh(ctx: Context) {
            try {
                requestListeningState(ctx, android.content.ComponentName(ctx, KankiTileService::class.java))
            } catch (e: RuntimeException) {
                android.util.Log.w("KankiTile", "refresh: ${e.javaClass.simpleName}")
            }
        }
    }

    override fun onStartListening() { refresh() }

    override fun onClick() {
        val ctx = applicationContext
        val up = VpnEngine.isUp()
        val cfg = LastConfig.cfg(ctx)
        // اگر هنوز اجازه‌ی VPN داده نشده یا کانفیگی نیست، خود اپ باز می‌شود
        if (!up && (cfg == null || VpnService.prepare(ctx) != null)) {
            val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(ctx, 3, i, PendingIntent.FLAG_IMMUTABLE))
            } else {
                // the only form below Android 14
                @Suppress("DEPRECATION") @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") startActivityAndCollapse(i)
            }
            return
        }
        qsTile?.apply { state = Tile.STATE_UNAVAILABLE; updateTile() }
        // the work runs in the app's one scope (AppState), never in a scope of its own per click; the tile is redrawn when the
        // state settles (AppState asks for it)
        AppState.from(ctx).tileToggle(up, cfg)
    }

    /** main thread only (onStartListening) */
    private fun refresh() {
        val up = VpnEngine.isUp()
        qsTile?.apply {
            state = if (up) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "Kanki VPN"
            if (android.os.Build.VERSION.SDK_INT >= 29) subtitle = if (up) tr("متصل") else tr("قطع")
            updateTile()
        }
    }
}

// ------------------------------------------------------------------ فهرست برنامه‌های نصب‌شده (تونل‌زنی انتخابی)

data class AppItem(val pkg: String, val label: String, val icon: ImageBitmap)

object AppsRepo {
    /** آیکون‌های خوانده‌شده (بسته ← آیکون)؛ خود فهرست هر بار از سیستم پرسیده می‌شود تا برنامه‌ی تازه‌نصب همان لحظه دیده شود */
    private val icons = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()

    fun load(ctx: Context): List<AppItem> {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != ctx.packageName }
            .map { ai ->
                val icon = icons.getOrPut(ai.packageName) { pm.getApplicationIcon(ai).toBitmap(72, 72).asImageBitmap() }
                AppItem(ai.packageName, pm.getApplicationLabel(ai).toString(), icon)
            }
            .sortedBy { it.label.lowercase() }
    }
}

/** بازی‌های نصب‌شده‌ی گوشی: دسته‌ی «بازی» خود اندروید، یا بازی‌های آنلاین معروف که این دسته را نگذاشته‌اند */
object GameApps {
    /** بازی‌های معروف با اسم دقیق */
    private val KNOWN = setOf("com.tencent.ig", "com.mobile.legends", "com.garena.game.codm", "com.vng.pubgmobile", "com.rekoo.pubgm",
        "com.miHoYo.GenshinImpact", "com.ea.gp.fifamobile", "com.netease.newspike")

    /** خانواده‌های بازی (همه‌ی بسته‌هایی که با این‌ها شروع می‌شوند) */
    private val PREFIXES = listOf("com.pubg.", "com.activision.callofduty.", "com.dts.freefire", "com.supercell.", "com.riotgames.")

    /** سرویس‌های گوگل که ورود و خرید بازی به آن‌هاست؛ همیشه با بازی‌ها رد می‌شوند */
    val GOOGLE = listOf("com.google.android.gms", "com.google.android.gsf")

    /** هرگز در تونل بازی (حتی اگر کاربر انتخاب کرده باشد): به‌روزرسانی و مرور سنگین جای بازی را می‌گیرد */
    val NEVER = setOf("com.android.vending", "com.android.chrome")

    fun isKnownGame(pkg: String) = pkg in KNOWN || PREFIXES.any { pkg.startsWith(it) }

    /**
     * بازی‌هایی که این اتصال باز می‌گذارد: انتخاب کاربر، یا اگر چیزی انتخاب نکرده بازی‌های پیداشده؛ هیچ‌وقت [NEVER]. خالی یعنی بازی‌ای نیست:
     * قبلاً با انتخاب فقط Chrome گیمینگ «وصل» می‌شد و هیچ برنامه‌ای اینترنت نداشت.
     */
    fun allowed(chosen: Set<String>, detect: () -> Collection<String>): Set<String> = chosen.ifEmpty { detect().toSet() } - NEVER

    /** بسته‌هایی که دروازه‌ی گیمینگ باز می‌گذارد */
    fun gatePackages(games: Collection<String>): List<String> = (games.filter { it !in NEVER } + GOOGLE).distinct()

    @Suppress("DEPRECATION")
    private fun isGameFlag(ai: android.content.pm.ApplicationInfo) = ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME != 0

    fun detect(ctx: Context): List<String> = runCatching {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(main, 0).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .filter { ai ->
                ai.packageName !in NEVER && (isKnownGame(ai.packageName) || ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME || isGameFlag(ai))
            }
            .map { it.packageName }
    }.getOrElse { e ->
        android.util.Log.w("KankiVPN", "game detection: ${e.javaClass.simpleName}")
        emptyList()
    }
}
