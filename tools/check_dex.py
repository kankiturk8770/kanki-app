#!/usr/bin/env python3
"""What R8 left in a release APK (app/proguard-rules.pro): what is found by name is still there, everything else has no name.

usage: python3 tools/check_dex.py [--fonts app/src/main/res/font] APK...
Exits 1 and says why when a name the app needs is gone, or a class of the app is still readable.
"""
import argparse
import struct
import sys
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

APP = "Lcafe/kankipro/vpn/"
BRIDGE = APP + "TProxyService;"
FONTS = APP + "R$font;"
# the four functions hev-socks5-tunnel registers by name and signature when its library loads (its src/hev-jni.c)
NATIVES = {
    "TProxyStartService": "(Ljava/lang/String;I)Z",
    "TProxyStopService": "()Z",
    "TProxyIsRunning": "()Z",
    "TProxyGetStats": "()[J",
}
MANIFEST = {APP + n + ";" for n in ("KankiApp", "MainActivity", "KankiHyService", "KankiTileService", "KankiActionReceiver")}
KEPT = MANIFEST | {BRIDGE, FONTS}
# a sample of what must never be readable (any other class of the app fails too)
SECRET = ("AppState", "SubscriptionApi", "Seal", "XrayCfg", "SecurePrefs")
NO_INDEX = 0xFFFFFFFF
ACC_PUBLIC, ACC_STATIC, ACC_NATIVE = 0x1, 0x8, 0x100


@dataclass
class DexClass:
    source: str | None
    fields: dict[str, tuple[str, int]] = field(default_factory=dict)  # name -> (type, access flags)
    methods: dict[str, tuple[str, int]] = field(default_factory=dict)  # name -> (signature, access flags)


def uleb(b: bytes, at: int) -> tuple[int, int]:
    value = shift = 0
    while True:
        byte = b[at]
        at += 1
        value |= (byte & 0x7F) << shift
        shift += 7
        if byte < 0x80:
            return value, at


def read_dex(b: bytes) -> dict[str, DexClass]:
    """The classes of one dex file (https://source.android.com/docs/core/runtime/dex-format)."""
    if b[:4] != b"dex\n":
        raise ValueError("not a dex file")
    n_str, o_str, n_type, o_type, n_proto, o_proto, n_field, o_field, n_meth, o_meth, n_cls, o_cls = struct.unpack_from("<12I", b, 56)

    def string(i: int) -> str:
        (at,) = struct.unpack_from("<I", b, o_str + 4 * i)
        _, at = uleb(b, at)
        return b[at:b.index(0, at)].decode("utf-8", "replace")

    types = [string(struct.unpack_from("<I", b, o_type + 4 * i)[0]) for i in range(n_type)]

    def signature(i: int) -> str:
        _, ret, params = struct.unpack_from("<3I", b, o_proto + 12 * i)
        args: tuple[int, ...] = ()
        if params:
            (size,) = struct.unpack_from("<I", b, params)
            args = struct.unpack_from(f"<{size}H", b, params + 4)
        return "(" + "".join(types[a] for a in args) + ")" + types[ret]

    out: dict[str, DexClass] = {}
    for i in range(n_cls):
        kind, _, _, _, source, _, data, _ = struct.unpack_from("<8I", b, o_cls + 32 * i)
        cls = DexClass(None if source == NO_INDEX else string(source))
        out[types[kind]] = cls
        if not data:
            continue
        counts = []
        for _ in range(4):
            n, data = uleb(b, data)
            counts.append(n)
        for part, n in enumerate(counts):
            index = 0
            for _ in range(n):
                step, data = uleb(b, data)
                index += step
                flags, data = uleb(b, data)
                if part < 2:
                    _, of, name = struct.unpack_from("<HHI", b, o_field + 8 * index)
                    cls.fields[string(name)] = (types[of], flags)
                else:
                    _, data = uleb(b, data)  # the code's offset
                    _, proto, name = struct.unpack_from("<HHI", b, o_meth + 8 * index)
                    cls.methods[string(name)] = (signature(proto), flags)
    return out


def problems(classes: dict[str, DexClass], fonts: set[str]) -> list[str]:
    bad = [f"{c} is gone (the manifest names it)" for c in sorted(MANIFEST - classes.keys())]
    bridge = classes.get(BRIDGE)
    if bridge is None:
        bad.append("TProxyService is gone: the tun2socks library cannot load")
    else:
        for name, sig in NATIVES.items():
            got, flags = bridge.methods.get(name, ("", 0))
            if got != sig or not flags & ACC_NATIVE:
                bad.append(f"TProxyService.{name}{sig} is not there as a native method")
    table = classes.get(FONTS)
    if table is None:
        bad.append("R$font is gone: the app would show the phone's own font")
    else:
        need = ACC_PUBLIC | ACC_STATIC
        bad += [f"R$font.{f} is gone" for f in sorted(fonts) if table.fields.get(f, ("", 0))[0] != "I" or table.fields[f][1] & need != need]
    bad += [f"{c} keeps its name" for c in sorted(classes) if c.startswith(APP) and c not in KEPT]
    ends = tuple(s + ";" for s in SECRET)
    bad += [f"{c} keeps its name" for c in sorted(classes) if not c.startswith(APP) and c[1:].rsplit("/", 1)[-1] in ends]
    bad += [f"{c} names its source file {k.source}" for c, k in sorted(classes.items()) if k.source and k.source.endswith((".kt", ".java"))]
    return bad


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--fonts", type=Path, default=Path("app/src/main/res/font"), help="the font files the build was made with")
    ap.add_argument("apk", nargs="+", type=Path)
    args = ap.parse_args()
    fonts = {f.stem for f in args.fonts.glob("*.ttf")}
    if not fonts:
        print(f"no fonts in {args.fonts}")
        return 1
    failed = False
    for apk in args.apk:
        classes: dict[str, DexClass] = {}
        with zipfile.ZipFile(apk) as z:
            for name in z.namelist():
                if "/" not in name and name.startswith("classes") and name.endswith(".dex"):
                    classes.update(read_dex(z.read(name)))
        bad = problems(classes, fonts)
        failed = failed or bool(bad)
        kept = sum(c in KEPT for c in classes)
        print(f"{apk.name}: {len(classes)} classes, {kept} of the app by name, {len(fonts)} fonts: {'FAILED' if bad else 'ok'}")
        for line in bad[:40]:
            print(f"  - {line}")
        if len(bad) > 40:
            print(f"  … and {len(bad) - 40} more")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
