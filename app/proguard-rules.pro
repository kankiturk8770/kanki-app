# R8 برای نسخه‌ی نهایی: فقط کتابخانه‌ها (کامپوز، کاتلین، اندرویدایکس) بهینه و کوچک می‌شوند.

# کد خود برنامه دست نخورد: hev-socks5-tunnel تابع‌های JNI را با اسم کلاس ثبت می‌کند (TProxyService)،
# فونت‌ها با بازتاب از R$font خوانده می‌شوند، سرویس‌ها از مانیفست ساخته می‌شوند.
-keep class cafe.kankipro.vpn.** { *; }

# نشانه‌هایی که بازتاب و کاتلین لازم دارند
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable

# مبهم‌سازی قوی‌تر: کلاس‌هایی که نگه داشته نشده‌اند (کتابخانه‌ها) به ریشه منتقل و دسترسی‌هاشان بازتر می‌شود
# تا R8 بیشتر ادغام و تغییرِ نام بدهد. کد cafe.kankipro.vpn و موتورها بالا نگه داشته شده‌اند، پس دست نمی‌خورند.
-allowaccessmodification
-repackageclasses ''
