import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---------------------------------------------------------------- امضای نسخه‌ی نهایی (release)
// روی گیت‌هاب: فایل کلید و رمزش از Secrets می‌آید (فایل .github/workflows/build.yml).
// روی کامپیوتر خودت: اگر کلید نبود، نسخه‌ی release با کلید دیباگ امضا می‌شود تا ساخت خطا ندهد
// (فقط برای تست؛ برای انتشار از APK ساخته‌شده روی گیت‌هاب استفاده کن).
val releaseKeystore = file("kanki-release.jks")
val releaseKeyPass: String? = System.getenv("KANKI_KEY_PASS")
val canSignRelease = releaseKeystore.exists() && !releaseKeyPass.isNullOrEmpty()

// The panel's addresses are never in the source: the build takes them from KANKI_PANEL_HOSTS (CI secret) or the
// Gradle property kankiPanelHosts (local.properties is not read for it). Entries may be split by commas, semicolons,
// spaces or new lines; each one becomes its origin "https://host[:port]" (the same rules as PanelLink.origin in the
// app: a missing scheme or http:// becomes https://, any path such as /admin, /panel, /sub, /sub/me and a trailing /
// is dropped, a user part or a bad host is refused). Without them the app still works with a full subscription link.
fun panelOrigin(entry: String): String? {
    var s = entry.filterNot { it.isISOControl() || it in '\u200b'..'\u200f' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' || it == '\ufeff' }
        .trim().trim('"', '\'', '<', '>', ' ')
    if (s.isEmpty()) return null
    val scheme = s.indexOf("://")
    if (scheme >= 0) {
        val p = s.substring(0, scheme).lowercase()
        if (p != "https" && p != "http") return null
        s = s.substring(scheme + 3)
    }
    val end = s.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }
    val auth = if (end >= 0) s.substring(0, end) else s
    if (auth.isEmpty() || '@' in auth || ' ' in auth) return null
    val colon = auth.lastIndexOf(':')
    val host = (if (colon >= 0) auth.substring(0, colon) else auth).lowercase().trimEnd('.')
    val port = if (colon >= 0) auth.substring(colon + 1).toIntOrNull() ?: return null else 443
    val hostRe = Regex("^[a-z0-9]([a-z0-9-]{0,62}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,62}[a-z0-9])?)*$")
    if (port !in 1..65535 || host.length > 253 || !hostRe.matches(host)) return null
    return if (port == 443) "https://$host" else "https://$host:$port"
}
val panelHostsRaw: String = System.getenv("KANKI_PANEL_HOSTS") ?: (project.findProperty("kankiPanelHosts") as String?) ?: ""
val panelHosts: String = panelHostsRaw.split(',', ';', ' ', '\n', '\r', '\t').mapNotNull { panelOrigin(it) }.distinct().joinToString(",")
// a secret that is set but gives no address would make a build that cannot log in with a code: stop the build
if (panelHostsRaw.isNotBlank() && panelHosts.isEmpty()) {
    throw GradleException("KANKI_PANEL_HOSTS is set but has no valid https://host[:port] entry")
}
logger.lifecycle("Kanki panel hosts in this build: ${panelHosts.split(',').count { it.isNotEmpty() }}")
// Optional SPKI pins of the panel's certificates (KANKI_PANEL_PINS: comma separated base64 SHA-256 of the public key;
// list the backup key too, so a renewed certificate keeps working). Empty = the system's CAs and the hostname only.
val panelPinsRaw: String = System.getenv("KANKI_PANEL_PINS") ?: (project.findProperty("kankiPanelPins") as String?) ?: ""
val panelPins: String = panelPinsRaw
    .split(",").map { it.trim() }.filter { Regex("^[A-Za-z0-9+/]{43}=$").matches(it) }.joinToString(",")
// a pin secret that is set but has no valid pin would silently build without pinning: stop the build
if (panelPinsRaw.isNotBlank() && panelPins.isEmpty()) {
    throw GradleException("KANKI_PANEL_PINS is set but has no valid base64 SHA-256 SPKI pin")
}

android {
    namespace = "cafe.kankipro.vpn"
    compileSdk = 36

    defaultConfig {
        applicationId = "cafe.kankipro.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = 149
        versionName = "1.57.11"
        // the app speaks Persian and English: the libraries' texts in other languages stay out
        resourceConfigurations += listOf("fa", "en")
        buildConfigField("String", "PANEL_HOSTS", "\"$panelHosts\"")
        buildConfigField("String", "PANEL_PINS", "\"$panelPins\"")
    }
    // یک APK جدا برای هر پردازنده (arm64 و armv7)، تا هر گوشی فقط هسته‌های خودش را بگیرد (کمتر از ۱۵ مگ).
    // نسخه‌ی شبیه‌ساز ساخته نمی‌شود؛ فقط همین دو پردازنده‌ی گوشی‌های واقعی.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }
    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseKeyPass
                keyAlias = "kanki"
                keyPassword = releaseKeyPass
            }
        }
    }
    buildTypes {
        release {
            // R8: کد نسخه‌ی نهایی، خود برنامه هم، بهینه، کوچک و مبهم می‌شود؛ فقط آنچه با اسمش پیدا می‌شود (پل JNI،
            // فونت‌ها، کلاس‌های مانیفست) می‌ماند (proguard-rules.pro) و tools/check_dex.py آن را می‌سنجد. منابع
            // بی‌استفاده هم حذف می‌شوند؛ فونت‌ها (با اسم پیدا می‌شوند) و صدای ربات در res/raw/keep.xml نگه داشته شده‌اند.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isDebuggable = false
            signingConfig = if (canSignRelease) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // the language is changed inside the app: a package that is split by language would arrive without the other one
    bundle { language { enableSplit = false } }
    // an error of Android Lint stops the build (strict-gate.yml runs it); the libraries bring their own reports
    lint {
        abortOnError = true
        checkDependencies = false
    }
    // عکس صفحه‌ها بدون گوشی (Shots.kt، Robolectric): منابع و فونت‌ها در تست هم باشند و RenderNodeها
    // (لایه‌های Compose) واقعاً کشیده شوند
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { t ->
                t.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                t.maxHeapSize = "3g"
                // the log of a failed run on GitHub says what failed, not only on which line
                t.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // libxray.so در واقع برنامه‌ی xray است؛ دست‌کاری (strip) نشود
            keepDebugSymbols += "**/libxray.so"
            // libawg.so هم برنامه‌ی هسته‌ی WireGuard/AmneziaWG است
            keepDebugSymbols += "**/libawg.so"
        }
        resources { excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/{AL2.0,LGPL2.1}", "META-INF/INDEX.LIST", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // فقط برای عکس صفحه‌ها (Shots.kt)؛ داخل فایل نصبی نمی‌رود
    testImplementation(composeBom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// ---------------------------------------------------------------- فونت‌ها و نقشه
// فونت‌های لاتین و نقشه‌ی کشورها در مخزن نیستند و پیش از هر ساخت همین‌جا آماده می‌شوند؛ همین یک جا برای همه (اندروید استودیو و
// همه‌ی workflowها). هر فایل از یک نسخه‌ی ثابت می‌آید و با هش خودش سنجیده می‌شود. روی گیت‌هاب نبودن هر کدام ساخت را متوقف می‌کند؛ روی
// کامپیوتر خودت فقط هشدار است و برنامه با فونت گوشی یا نقشه‌ی خالی اجرا می‌شود. فونت فارسی (Vazirmatn) در خود مخزن است.
val fetchAssets by tasks.registering {
    group = "kanki"
    description = "فونت‌های لاتین و نقشه‌ی کشورها را اگر نبودند آماده می‌کند"
    val fontDir = file("src/main/res/font")
    val assetDir = file("src/main/assets")
    val work = layout.buildDirectory.dir("fetched").get().asFile
    val packer = rootProject.file("tools/packmap.py")
    val onCi = System.getenv("CI") == "true"
    doLast {
        fun missing(what: String) {
            if (onCi) throw GradleException(what)
            logger.warn("هشدار: $what؛ برنامه با پیش‌فرض اجرا می‌شود")
        }
        fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

        // the file with exactly this hash, or null: every address is asked up to three times, with a growing pause
        fun grab(name: String, sha: String, vararg urls: String): File? {
            val dest = File(work, name)
            if (dest.exists() && sha256(dest) == sha) return dest
            work.mkdirs()
            for (round in 0 until 3) {
                if (round > 0) Thread.sleep((1L shl round) * 1000 + (0..500).random())
                for (u in urls) {
                    val c = URI(u).toURL().openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 15000
                        c.readTimeout = 30000
                        if (c.responseCode != 200) {
                            logger.warn("دانلود نشد: $u (HTTP ${c.responseCode})")
                            continue
                        }
                        c.inputStream.use { input -> dest.outputStream().use { out -> input.copyTo(out) } }
                        if (sha256(dest) == sha) return dest
                        logger.warn("هش فایل دانلودشده درست نیست: $u")
                    } catch (e: java.io.IOException) {
                        logger.warn("دانلود نشد: $u (${e.message})")
                    } finally {
                        c.disconnect()
                    }
                }
            }
            dest.delete()
            return null
        }

        // false: this machine does not have the program. A program that fails stops the build with its own words
        fun run(vararg cmd: String): Boolean {
            val p = try { ProcessBuilder(*cmd).redirectErrorStream(true).start() } catch (e: java.io.IOException) { return false }
            val said = p.inputStream.bufferedReader().readText()
            if (p.waitFor() != 0) throw GradleException("${cmd[0]}: $said")
            logger.info(said)
            return true
        }

        // google/fonts at one commit. Poppins is Latin only here: Persian is Vazirmatn's, and its Devanagari is nobody's
        val fonts = "d50d12f162efc7bde4ce60f64b03949c56c9f317/ofl"
        fun font(name: String, path: String, sha: String, only: String?) {
            val dest = File(fontDir, name)
            if (dest.exists() && dest.length() > 0) return
            val whole = grab(name, sha, "https://raw.githubusercontent.com/google/fonts/$fonts/$path", "https://github.com/google/fonts/raw/$fonts/$path")
                ?: return missing("فونت $name دانلود نشد")
            fontDir.mkdirs()
            val part = File(work, "part-$name")
            // without fonttools the whole font goes in: the same look, only a larger file
            val cut = only != null && run("pyftsubset", whole.path, "--unicodes=$only", "--layout-features=*", "--output-file=${part.path}")
            (if (cut) part else whole).copyTo(dest, overwrite = true)
        }
        val latin = "U+0020-007E,U+00A0-00FF,U+2000-206F,U+2190-21FF,U+221E"
        font("poppins_semibold.ttf", "poppins/Poppins-SemiBold.ttf", "d3bf1bdaf0550e83da9ac0b1d1d9fe6db086835a83aa28578e609a394b9a0286", latin)
        font("poppins_bold.ttf", "poppins/Poppins-Bold.ttf", "983676516167748b74de6f4771fb384c664fd913acb8b471122ecacf5da5ea6c", latin)
        font("orbitron.ttf", "orbitron/Orbitron%5Bwght%5D.ttf", "f42db2dd16e642258e35782916eceb1dcdbea06fb958d77ad71dc5963587e8fd", null)

        // the map: Natural Earth 5.1.2, packed (its text is ten times as large and never goes into the app)
        File(assetDir, "countries.geojson").delete()   // left by a build before 1.57.7
        val map = File(assetDir, "countries.bin")
        if (!map.exists() || map.length() == 0L || map.lastModified() < packer.lastModified()) {
            val file = "v5.1.2/geojson/ne_50m_admin_0_countries.geojson"
            val text = grab(
                "countries.geojson", "3e458fc036ad0a66411f2c1e6cac49c5d7bfb81cb1123bc513b22511a2b7fdeb",
                "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/$file", "https://github.com/nvkelso/natural-earth-vector/raw/$file",
            )
            when {
                text == null -> missing("نقشه‌ی کشورها دانلود نشد")
                listOf("python3", "python", "py").none { run(it, packer.path, text.path, map.path) } -> missing("نقشه ساخته نشد: پایتون روی این کامپیوتر نیست")
            }
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchAssets) }
