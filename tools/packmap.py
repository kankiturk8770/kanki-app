#!/usr/bin/env python3
"""Natural Earth's countries (geojson) -> countries.bin, the map MapView.kt reads. The build makes it (fetchAssets in app/build.gradle.kts).

usage: python3 tools/packmap.py SOURCE.geojson OUT.bin

KMAP2, little endian:
  "KMAP2", int32 countries
  each country: its ISO code in 2 letters ("--": it has none), float64 LABEL_X, float64 LABEL_Y (NaN: it has none), uint16 rings
  each ring: uint16 points, then int16 x, int16 y of every point in hundredths of a degree
Points and precision are those of the Windows app's KMAP1 (windows/tools/packmap.py); the labels are new here.
"""
import json
import math
import os
import struct
import sys
from pathlib import Path

NEAR = 0.06  # degrees: a point this close to the last kept one is not drawn
WORLD = 200  # fewer countries than this is not a map of the world


def iso_of(properties: dict) -> str:
    for key in ("ISO_A2_EH", "ISO_A2", "iso_a2"):
        code = properties.get(key) or ""
        if len(code) == 2:
            return code.upper()
    return "--"


def thin(ring: list) -> list[tuple[int, int]]:
    kept = []
    px = py = 0.0
    for k, point in enumerate(ring):
        x, y = float(point[0]), float(point[1])
        if k == 0 or k == len(ring) - 1 or abs(x - px) + abs(y - py) > NEAR:
            kept.append((round(x * 100), round(y * 100)))
            px, py = x, y
    return kept


def rings_of(geometry: dict) -> list:
    kind = geometry["type"]
    if kind == "Polygon":
        return geometry["coordinates"]
    if kind == "MultiPolygon":
        return [ring for polygon in geometry["coordinates"] for ring in polygon]
    raise ValueError(f"unknown geometry {kind}")


def pack(features: list) -> tuple[bytes, int]:
    out = [b"KMAP2", struct.pack("<i", len(features))]
    total = 0
    for f in features:
        properties = f["properties"]
        x, y = properties.get("LABEL_X"), properties.get("LABEL_Y")
        label = (float(x), float(y)) if x is not None and y is not None else (math.nan, math.nan)
        rings = [thin(r) for r in rings_of(f["geometry"])]
        out.append(iso_of(properties).encode("ascii") + struct.pack("<ddH", *label, len(rings)))
        for ring in rings:
            out.append(struct.pack(f"<H{2 * len(ring)}h", len(ring), *(v for point in ring for v in point)))
            total += len(ring)
    return b"".join(out), total


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    source, out = Path(sys.argv[1]), Path(sys.argv[2])
    features = json.loads(source.read_text(encoding="utf-8"))["features"]
    if len(features) < WORLD:
        print(f"{source} has only {len(features)} countries", file=sys.stderr)
        return 1
    data, points = pack(features)
    out.parent.mkdir(parents=True, exist_ok=True)
    part = out.with_name(out.name + ".part")
    part.write_bytes(data)
    os.replace(part, out)
    print(f"{out.name}: {len(features)} countries, {points} points, {len(data)} bytes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
