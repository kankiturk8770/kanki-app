# R8 برای نسخه‌ی نهایی: همه‌ی کد، هم کتابخانه‌ها (کامپوز، کاتلین، اندرویدایکس) و هم کد خود برنامه، بهینه، کوچک و
# مبهم می‌شود. فقط آنچه با اسمش پیدا می‌شود نگه داشته شده؛ tools/check_dex.py پس از هر ساخت همین را روی خود APK می‌سنجد.

# پل JNI: hev-socks5-tunnel تابع‌هایش را هنگام بار شدن با اسم همین کلاس و همین متدها ثبت می‌کند
# (RegisterNatives؛ در build.yml: -DPKGNAME=cafe/kankipro/vpn -DCLSNAME=TProxyService). یک اسم عوض شود، کتابخانه بار نمی‌شود.
-keep class cafe.kankipro.vpn.TProxyService {
    native <methods>;
}

# فونت‌ها با اسمشان و بازتاب از R$font خوانده می‌شوند (fontRes در Fonts.kt)، چون بعضی فقط هنگام ساخت دانلود می‌شوند.
# خود فایل‌هایشان را res/raw/keep.xml نگه می‌دارد.
-keep class cafe.kankipro.vpn.R$font {
    public static int *;
}

# کلاس‌هایی که اندروید از روی اسمشان در مانیفست می‌سازد (AAPT2 هم برای هر کدام همین قانون را می‌نویسد)
-keep class cafe.kankipro.vpn.KankiApp { <init>(); }
-keep class cafe.kankipro.vpn.MainActivity { <init>(); }
-keep class cafe.kankipro.vpn.KankiHyService { <init>(); }
-keep class cafe.kankipro.vpn.KankiTileService { <init>(); }
-keep class cafe.kankipro.vpn.KankiActionReceiver { <init>(); }

# چیز دیگری با اسم پیدا نمی‌شود: فیلدهای BuildConfig ثابت‌اند و کامپایلر مقدارشان را همان‌جا می‌گذارد، و برنامه هیچ
# Serializable، Parcelable یا enum خوانده‌شده با valueOf ندارد. کلاس تازه‌ای که با بازتاب یا JNI پیدا شود باید این‌جا بیاید.

# نشانه‌هایی که بازتاب و کاتلین لازم دارند. اسم فایل و شماره‌ی خط‌ها (SourceFile، LineNumberTable) نه: ساختار کد را لو می‌دهند
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# کلاس‌هایی که نگه داشته نشده‌اند به ریشه منتقل و دسترسی‌هاشان بازتر می‌شود تا R8 بیشتر ادغام و تغییرِ نام بدهد
-allowaccessmodification
-repackageclasses ''
