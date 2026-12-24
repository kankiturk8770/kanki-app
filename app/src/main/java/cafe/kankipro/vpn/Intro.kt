package cafe.kankipro.vpn

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * صداهای کوتاه برنامه با SoundPool.
 * صدا یک بار از قبل بارگذاری می‌شود و خود SoundPool در این شیء نگه داشته می‌شود؛ پس (برخلاف
 * MediaPlayer محلی که ممکن بود وسط پخش جمع‌آوری شود یا هنوز آماده نباشد) هر بار پخش می‌شود.
 * اگر هنوز بارگذاری تمام نشده باشد، همان لحظه که آماده شد پخش می‌شود (اگر خیلی دیر نشده باشد).
 * صدا زدن‌ها از رشته‌ی اصلی‌اند و شنونده‌ی بارگذاری از رشته‌ی خود SoundPool؛ همه زیر قفل همین شیء.
 */
object Sfx {
    // the load-complete listener runs on SoundPool's own thread: every field below is read and written under this object's lock
    private var pool: SoundPool? = null
    /** شناسه‌ی منبع ← شناسه‌ی صدا در SoundPool */
    private val ids = HashMap<Int, Int>()
    private val ready = HashSet<Int>()
    /** صداهایی که قبل از آماده شدن درخواست شده‌اند: (بلندی، زمان درخواست) */
    private val pending = HashMap<Int, Pair<Float, Long>>()

    private fun pool(): SoundPool = synchronized(this) {
        pool ?: SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
            .also { p ->
                p.setOnLoadCompleteListener { sp, id, status -> loaded(sp, id, status) }
                pool = p
            }
    }

    private fun loaded(sp: SoundPool, id: Int, status: Int) {
        if (status != 0) {
            android.util.Log.w("KankiSfx", "sound $id: status $status")
            synchronized(this) { pending.remove(id) }
            return
        }
        val wanted = synchronized(this) {
            ready.add(id)
            pending.remove(id)
        }
        wanted?.let { (v, at) -> if (SystemClock.uptimeMillis() - at < 1500) sp.play(id, v, v, 1, 0, 1f) }
    }

    /** the sound's id in the pool, loading it the first time; null if the resource could not be loaded */
    private fun idOf(ctx: Context, res: Int): Int? = synchronized(this) {
        ids[res]?.let { return it }
        val id = try {
            pool().load(ctx.applicationContext, res, 1)
        } catch (e: android.content.res.Resources.NotFoundException) {
            android.util.Log.w("KankiSfx", "sound $res: ${e.javaClass.simpleName}")
            0
        }
        if (id == 0) null else id.also { ids[res] = it }
    }

    fun preload(ctx: Context, res: Int) {
        idOf(ctx, res)
    }

    fun play(ctx: Context, res: Int, volume: Float = 1f) {
        val id = idOf(ctx, res) ?: return
        val p = synchronized(this) {
            if (id in ready) pool else { pending[id] = volume to SystemClock.uptimeMillis(); null }
        }
        p?.play(id, volume, volume, 1, 0, 1f)
    }

    fun soundOn(ctx: Context) = SecurePrefs.get(ctx).getBoolean("sound", true)
}

/** صفحه‌ی شروع (بی‌صدا): لوگو روشن می‌شود و نام برنامه باز می‌شود (تصویر در [SplashVisual]) */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val done by rememberUpdatedState(onDone)
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        // صدای باز شدن قفل از همین حالا آماده می‌شود تا بعد از ورود حتماً پخش شود
        Sfx.preload(ctx, R.raw.kanki_switch)
        // نقشه هم، تا خانه از اولین فریم با خشکی‌ها دیده شود نه فقط با سنجاق‌ها
        launch(Dispatchers.Default) { MapData.load(ctx) }
        p.animateTo(1f, tween((SPLASH_SEC * 1000).toInt(), easing = LinearEasing))
        done()
    }
    SplashVisual(lit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { p.value }
}

/** باز شدن قفل بعد از تأیید اشتراک (تصویر در [UnlockVisual]) */
@Composable
fun UnlockScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(Unit) {
        if (Sfx.soundOn(ctx)) {
            Sfx.preload(ctx, R.raw.kanki_switch)
            delay((UNLOCK_CLICK_SEC * 1000).toLong())
            Sfx.play(ctx, R.raw.kanki_switch, 0.9f)
        }
    }
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween((UNLOCK_SEC * 1000).toInt(), easing = LinearEasing))
        done()
    }
    UnlockVisual { p.value }
}
