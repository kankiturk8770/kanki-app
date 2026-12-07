#!/usr/bin/env python3
"""
یک‌بار اجرا می‌شود:
۱. کلید امضای فعلی را از مخزن می‌گیرد (همان کلید، تا آپدیت‌ها روی نسخه‌ی قبلی نصب شوند)
۲. رمزش را به یک رمز تصادفی جدید عوض می‌کند (رمز قبلی لو رفته حساب می‌شود؛ رمز قبلی را با OLD_PASS می‌دهی)
۳. کلید و رمز جدید را در GitHub Secrets ذخیره می‌کند
۴. یک نسخه‌ی پشتیبان در /root/kanki-keystore-backup می‌گذارد
"""
import base64, json, os, secrets, subprocess, sys, tempfile, urllib.request

GHT = os.environ.get("GHT", "")
U = os.environ.get("U", "")
REPO = f"{U}/kanki-app"
# رمز فعلی کلید را داخل فایل نمی‌نویسیم؛ هنگام اجرا به‌صورت متغیر محیطی داده می‌شود:
#   GHT=توکن  U=نام_کاربری  OLD_PASS=رمز_فعلی  python3 tools/setup_secrets.py
OLD_PASS = os.environ.get("OLD_PASS", "")
if not GHT or not U or not OLD_PASS:
    sys.exit("❌ سه متغیر GHT (توکن گیت‌هاب) ، U (نام کاربری) و OLD_PASS (رمز فعلی کلید) باید مقدار داشته باشند")

try:
    from nacl import encoding, public
except ImportError:
    subprocess.run([sys.executable, "-m", "pip", "install", "-q", "pynacl", "--break-system-packages"], check=True)
    from nacl import encoding, public


def api(method, path, data=None, raw=False):
    req = urllib.request.Request(
        f"https://api.github.com{path}", method=method,
        data=json.dumps(data).encode() if data is not None else None,
        headers={
            "Authorization": f"Bearer {GHT}",
            "Accept": "application/vnd.github.raw" if raw else "application/vnd.github+json",
            "Content-Type": "application/json",
        },
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        body = r.read()
        return body if raw else (json.loads(body) if body else {})


def private_write(path, data):
    """the file is 0600 from its first byte (no window where another user can read the key or its password)"""
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(data)
    os.chmod(path, 0o600)


# passwords reach keytool through its environment (-…:env), never its command line (visible in ps)
def keytool(*args, env):
    subprocess.run(["keytool", *args], check=True, env={**os.environ, **env})


new = secrets.token_hex(16)
# the temporary key is removed with its folder whatever happens
with tempfile.TemporaryDirectory() as tmp:
    # ۱) کلید فعلی از مخزن
    b64 = api("GET", f"/repos/{REPO}/contents/app/kanki-release.jks.b64", raw=True).decode()
    jks = os.path.join(tmp, "k.jks")
    private_write(jks, base64.b64decode(b64))

    # ۲) رمز جدید (همان کلید ⇒ امضای اپ عوض نمی‌شود)
    pw = {"KANKI_OLD_PASS": OLD_PASS, "KANKI_NEW_PASS": new}
    keytool("-storepasswd", "-keystore", jks, "-storepass:env", "KANKI_OLD_PASS", "-new:env", "KANKI_NEW_PASS", env=pw)
    keytool("-keypasswd", "-keystore", jks, "-alias", "kanki", "-storepass:env", "KANKI_NEW_PASS",
            "-keypass:env", "KANKI_OLD_PASS", "-new:env", "KANKI_NEW_PASS", env=pw)
    with open(jks, "rb") as f:
        key = f.read()

# ۳) ذخیره در GitHub Secrets (رمزنگاری با کلید عمومی مخزن)
pk = api("GET", f"/repos/{REPO}/actions/secrets/public-key")
box = public.SealedBox(public.PublicKey(pk["key"].encode(), encoding.Base64Encoder()))


def put(name, value):
    enc = base64.b64encode(box.encrypt(value.encode())).decode()
    api("PUT", f"/repos/{REPO}/actions/secrets/{name}", {"encrypted_value": enc, "key_id": pk["key_id"]})


put("KANKI_KEYSTORE", base64.b64encode(key).decode())
put("KANKI_KEY_PASS", new)

# ۴) پشتیبان
bk = "/root/kanki-keystore-backup"
os.makedirs(bk, mode=0o700, exist_ok=True)
os.chmod(bk, 0o700)
private_write(f"{bk}/kanki-release.jks", key)
os.chmod(f"{bk}/kanki-release.jks", 0o600)
private_write(f"{bk}/password.txt", (new + "\n").encode())
print("✅ کلید و رمز جدید در GitHub Secrets ذخیره شد")
print(f"📦 پشتیبان: {bk}/  (این پوشه را جای امن نگه دار)")
