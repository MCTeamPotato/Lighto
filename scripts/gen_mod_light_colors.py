#!/usr/bin/env python3
"""Generate Lighto color tables for modded blocks from the mods' own textures.

Pipeline:
    1. read lighto_light_emission.json, dumped in game by LightEmissionDetection
    2. resolve every emitting block to a texture through blockstate -> model chain
       (the same sprite the in-game suggestion uses, plus a name-based fallback)
    3. average the texture's bright coloured pixels into one RGB and soften it
    4. write assets/lighto/lighto/<namespace>.json, or merge into the existing file

The averaging mirrors me.kall.lighto.edit.SuggestedColors: pixels are weighted by
saturation^2 * value * alpha and the result is normalized to 255 on its brightest
channel, which is what the light engine expects.

No third-party dependencies: PNG decoding only uses zlib from the standard library.

Examples:
    python scripts/gen_mod_light_colors.py --minecraft "C:/.../instance/minecraft"
    python scripts/gen_mod_light_colors.py --mods mods --emission emission.json --namespaces twilightforest
    python scripts/gen_mod_light_colors.py --minecraft ... --mode overwrite --only thawing
"""

from __future__ import annotations

import argparse
import json
import struct
import sys
import zlib
from collections import defaultdict
from pathlib import Path
from typing import Iterable
from zipfile import ZipFile

MIN_ALPHA = 16
MIN_SATURATION = 0.12
DEFAULT_SATURATION_SCALE = 0.8
MAX_MODEL_DEPTH = 64


# ---------------------------------------------------------------- PNG decoding


class PngError(Exception):
    pass


def _unfilter(line: bytearray, prev: bytes, bpp: int, filter_type: int) -> bytearray:
    if filter_type == 0:
        return line
    if filter_type == 1:  # Sub
        for i in range(bpp, len(line)):
            line[i] = (line[i] + line[i - bpp]) & 0xFF
        return line
    if filter_type == 2:  # Up
        for i in range(len(line)):
            line[i] = (line[i] + prev[i]) & 0xFF
        return line
    if filter_type == 3:  # Average
        for i in range(len(line)):
            left = line[i - bpp] if i >= bpp else 0
            line[i] = (line[i] + ((left + prev[i]) >> 1)) & 0xFF
        return line
    if filter_type == 4:  # Paeth
        for i in range(len(line)):
            a = line[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            p = a + b - c
            pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
            pred = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
            line[i] = (line[i] + pred) & 0xFF
        return line
    raise PngError(f"unknown filter type {filter_type}")


def decode_png(data: bytes) -> list[tuple[int, int, int, int]]:
    """Decode a PNG into a flat list of RGBA tuples. 8-bit, non-interlaced only."""
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise PngError("not a PNG")

    pos = 8
    width = height = bit_depth = color_type = interlace = None
    palette: list[tuple[int, int, int]] = []
    trns = b""
    idat = bytearray()

    while pos + 8 <= len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        chunk_type = data[pos + 4:pos + 8]
        chunk = data[pos + 8:pos + 8 + length]
        pos += 12 + length

        if chunk_type == b"IHDR":
            width, height, bit_depth, color_type, _, _, interlace = struct.unpack(">IIBBBBB", chunk)
        elif chunk_type == b"PLTE":
            palette = [tuple(chunk[i:i + 3]) for i in range(0, len(chunk) - 2, 3)]
        elif chunk_type == b"tRNS":
            trns = chunk
        elif chunk_type == b"IDAT":
            idat += chunk
        elif chunk_type == b"IEND":
            break

    if width is None:
        raise PngError("missing IHDR")
    if interlace:
        raise PngError("interlaced PNG")
    if bit_depth != 8:
        raise PngError(f"unsupported bit depth {bit_depth}")

    channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}.get(color_type)
    if channels is None:
        raise PngError(f"unsupported colour type {color_type}")

    bpp = channels
    row_len = width * channels
    raw = zlib.decompress(bytes(idat))

    rows: list[bytes] = []
    prev = bytes(row_len)
    offset = 0
    for _ in range(height):
        filter_type = raw[offset]
        offset += 1
        line = bytearray(raw[offset:offset + row_len])
        offset += row_len
        rows.append(bytes(_unfilter(line, prev, bpp, filter_type)))
        prev = rows[-1]

    pixels: list[tuple[int, int, int, int]] = []
    for row in rows:
        for x in range(width):
            base = x * channels
            if color_type == 6:
                pixels.append((row[base], row[base + 1], row[base + 2], row[base + 3]))
            elif color_type == 2:
                pixels.append((row[base], row[base + 1], row[base + 2], 255))
            elif color_type == 4:
                pixels.append((row[base], row[base], row[base], row[base + 1]))
            elif color_type == 0:
                pixels.append((row[base], row[base], row[base], 255))
            else:
                index = row[base]
                if index >= len(palette):
                    pixels.append((0, 0, 0, 0))
                else:
                    r, g, b = palette[index]
                    a = trns[index] if index < len(trns) else 255
                    pixels.append((r, g, b, a))
    return pixels


# ------------------------------------------------------------------ colour maths


def _hsb(r: int, g: int, b: int) -> tuple[float, float, float]:
    rf, gf, bf = r / 255.0, g / 255.0, b / 255.0
    high = max(rf, gf, bf)
    low = min(rf, gf, bf)
    delta = high - low
    saturation = 0.0 if high <= 0.0 else delta / high
    if delta <= 0.0:
        return 0.0, saturation, high
    if high == rf:
        hue = ((gf - bf) / delta) % 6.0
    elif high == gf:
        hue = (bf - rf) / delta + 2.0
    else:
        hue = (rf - gf) / delta + 4.0
    return hue / 6.0, saturation, high


def _rgb(hue: float, saturation: float, value: float) -> tuple[int, int, int]:
    hue = (hue % 1.0) * 6.0
    i = int(hue)
    f = hue - i
    p = value * (1.0 - saturation)
    q = value * (1.0 - saturation * f)
    t = value * (1.0 - saturation * (1.0 - f))
    r, g, b = [(value, t, p), (q, value, p), (p, value, t),
               (p, q, value), (t, p, value), (value, p, q)][i % 6]
    return round(r * 255), round(g * 255), round(b * 255)


class TextureData:
    """Weighted colour statistics of one texture, kept instead of its pixels."""

    __slots__ = ("visible", "weight", "saturation", "brightness", "red", "green", "blue")

    def __init__(self, pixels: Iterable[tuple[int, int, int, int]]):
        weight_sum = saturation_sum = red = green = blue = 0.0
        alpha_total = luminance = 0.0

        for r, g, b, a in pixels:
            if a < MIN_ALPHA:
                continue
            alpha = a / 255.0
            hue, saturation, value = _hsb(r, g, b)
            luminance += value * alpha
            alpha_total += alpha

            weight = saturation * saturation * value * alpha
            if weight <= 0.0:
                continue
            weight_sum += weight
            saturation_sum += saturation * weight
            red += r * weight
            green += g * weight
            blue += b * weight

        self.visible = alpha_total > 0.0
        self.weight = weight_sum
        self.saturation = 0.0 if weight_sum <= 0.0 else saturation_sum / weight_sum
        self.brightness = 0.0 if alpha_total <= 0.0 else luminance / alpha_total
        self.red = red
        self.green = green
        self.blue = blue

    def color(self, saturation_scale: float) -> str | None:
        if self.weight < 1.0e-4:
            return None
        if self.saturation < MIN_SATURATION:
            return None

        peak = max(self.red, self.green, self.blue) / self.weight
        rgb = (round(self.red / self.weight * 255.0 / peak),
               round(self.green / self.weight * 255.0 / peak),
               round(self.blue / self.weight * 255.0 / peak))
        return soften(rgb, saturation_scale)


def soften(rgb: tuple[int, int, int], scale: float) -> str:
    hue, saturation, _ = _hsb(*rgb)
    r, g, b = _rgb(hue, min(1.0, saturation * scale), 1.0)
    return f"#{r:02x}{g:02x}{b:02x}"


# ---------------------------------------------------------------- asset indexing


class AssetIndex:
    def __init__(self, jars: list[Path]):
        self.zips: list[ZipFile] = []
        self.names: list[set[str]] = []
        self.by_namespace: dict[str, list[int]] = defaultdict(list)

        for jar in jars:
            try:
                archive = ZipFile(jar)
            except Exception:
                print(f"  skip unreadable jar {jar.name}", file=sys.stderr)
                continue
            index = len(self.zips)
            self.zips.append(archive)
            entries = {name for name in archive.namelist() if name.startswith("assets/")}
            self.names.append(entries)
            namespaces = {name[7:].split("/", 1)[0] for name in entries if "/" in name[7:]}
            for namespace in namespaces:
                self.by_namespace[namespace].append(index)

        self.texture_cache: dict[str, TextureData | None] = {}

    def read(self, namespace: str, path: str) -> bytes | None:
        """Read assets/<namespace>/<path>; later jars override earlier ones."""
        entry = f"assets/{namespace}/{path}"
        for index in reversed(self.by_namespace.get(namespace, [])):
            if entry in self.names[index]:
                return self.zips[index].read(entry)
        return None

    def json(self, namespace: str, path: str) -> dict | None:
        data = self.read(namespace, path)
        if data is None:
            return None
        try:
            return json.loads(data.decode("utf-8"))
        except Exception:
            return None

    def texture(self, namespace: str, path: str) -> TextureData | None:
        key = f"{namespace}:{path}"
        if key not in self.texture_cache:
            data = self.read(namespace, f"textures/{path}.png")
            try:
                self.texture_cache[key] = TextureData(decode_png(data)) if data else None
            except PngError as error:
                print(f"  {key}: {error}", file=sys.stderr)
                self.texture_cache[key] = None
        return self.texture_cache[key]

    def close(self) -> None:
        for archive in self.zips:
            archive.close()


def split_id(resource_id: str, default_namespace: str = "minecraft") -> tuple[str, str]:
    if ":" in resource_id:
        namespace, path = resource_id.split(":", 1)
        return namespace, path
    return default_namespace, resource_id


def blockstate_model(index: AssetIndex, namespace: str, path: str) -> str | None:
    state = index.json(namespace, f"blockstates/{path}.json")
    if not state:
        return None

    variants = state.get("variants")
    if isinstance(variants, dict) and variants:
        entry = variants.get("") or variants[sorted(variants)[0]]
        if isinstance(entry, list):
            entry = entry[0] if entry else None
        if isinstance(entry, dict):
            return entry.get("model")

    parts = state.get("multipart")
    if isinstance(parts, list):
        for part in parts:
            apply = part.get("apply") if isinstance(part, dict) else None
            if isinstance(apply, list):
                apply = apply[0] if apply else None
            if isinstance(apply, dict) and apply.get("model"):
                return apply["model"]
    return None


def model_textures(index: AssetIndex, model_id: str) -> dict[str, str | None]:
    """Resolve the texture map of a model chain, child entries first."""
    layers: list[dict[str, str]] = []
    current: str | None = model_id
    depth = 0
    while current and depth < MAX_MODEL_DEPTH:
        namespace, path = split_id(current)
        data = index.json(namespace, f"models/{path}.json")
        if not data:
            break
        textures = data.get("textures")
        if isinstance(textures, dict):
            layers.append(textures)
        parent = data.get("parent")
        current = parent if isinstance(parent, str) else None
        depth += 1

    resolved: dict[str, str | None] = {}
    for layer in layers:
        for key, value in layer.items():
            if key in resolved:
                continue
            resolved[key] = _resolve_variable(value, layers, depth=0)
    return resolved


def _resolve_variable(value, layers: list[dict[str, str]], depth: int) -> str | None:
    while isinstance(value, str) and value.startswith("#"):
        if depth > 32:
            return None
        key = value[1:]
        found = None
        for layer in layers:
            if key in layer:
                found = layer[key]
                break
        if found is None:
            return None
        value = found
        depth += 1
    return value if isinstance(value, str) else None


def block_texture(index: AssetIndex, namespace: str, path: str, pick: str) -> tuple[TextureData | None, str]:
    """Resolve the block's texture, then fall back to the texture named after the block."""
    model = blockstate_model(index, namespace, path)
    candidates: list[tuple[float, str, TextureData]] = []

    if model:
        textures = model_textures(index, model)
        for key, value in textures.items():
            if not value:
                continue
            texture_namespace, texture_path = split_id(value)
            if not texture_path.startswith("block/"):
                continue
            texture = index.texture(texture_namespace, texture_path)
            if texture is None or not texture.visible:
                continue
            if pick == "particle" and key == "particle":
                return texture, texture_path
            candidates.append((texture.brightness, texture_path, texture))

        if pick == "particle":
            for key in ("all", "texture", "side"):
                value = textures.get(key)
                if not value:
                    continue
                texture_namespace, texture_path = split_id(value)
                if not texture_path.startswith("block/"):
                    continue
                texture = index.texture(texture_namespace, texture_path)
                if texture is not None and texture.visible:
                    return texture, texture_path

    if candidates:
        candidates.sort(key=lambda item: item[0], reverse=True)
        return candidates[0][2], candidates[0][1]

    texture = index.texture(namespace, f"block/{path}")
    if texture is None:
        return None, "no texture"
    if not texture.visible:
        return None, "texture is fully transparent"
    return texture, f"block/{path}"


# ----------------------------------------------------------------------- driver


def load_emission(path: Path) -> dict[str, int]:
    with path.open("r", encoding="utf-8") as stream:
        data = json.load(stream)
    return {block_id: int(level) for block_id, level in data.items() if isinstance(level, int) and level > 0}


def generate_namespace(index: AssetIndex, namespace: str, blocks: list[str], saturation_scale: float, pick: str, verbose: bool) -> tuple[dict[str, str], list[str]]:
    colors: dict[str, str] = {}
    skipped: list[str] = []

    for block_id in blocks:
        path = block_id.split(":", 1)[1]
        texture, source = block_texture(index, namespace, path, pick)
        if verbose:
            print(f"    {block_id} <- {source}")
        if texture is None:
            skipped.append(f"{block_id}: {source}")
            continue

        color = texture.color(saturation_scale)
        if color is None:
            reason = "has no coloured pixel" if texture.weight < 1.0e-4 else "is achromatic"
            skipped.append(f"{block_id}: {source} {reason}")
            continue

        colors[block_id] = color

    return colors, skipped


def write_table(output: Path, namespace: str, colors: dict[str, str], mode: str) -> tuple[int, int]:
    """Write or merge one namespace table; returns (added, total)."""
    target = output / f"{namespace}.json"
    existing: dict[str, str] = {}

    if target.exists() and mode != "overwrite":
        try:
            with target.open("r", encoding="utf-8") as stream:
                existing = json.load(stream).get("colors", {})
        except Exception:
            print(f"  {target.name}: unreadable, overwriting", file=sys.stderr)

    merged = dict(existing)
    added = 0
    for block_id, color in colors.items():
        if block_id in merged:
            continue
        merged[block_id] = color
        added += 1

    if not merged:
        return 0, 0

    target.parent.mkdir(parents=True, exist_ok=True)
    with target.open("w", encoding="utf-8", newline="\n") as stream:
        json.dump({"colors": dict(sorted(merged.items()))}, stream, indent=2)
        stream.write("\n")
    return added, len(merged)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Generate Lighto colour tables from mod jars.")
    parser.add_argument("--minecraft", type=Path, help="instance minecraft directory (mods/ and lighto_light_emission.json)")
    parser.add_argument("--mods", type=Path, help="directory holding the mod jars (default: <minecraft>/mods)")
    parser.add_argument("--emission", type=Path, help="emission dump (default: <minecraft>/lighto_light_emission.json)")
    parser.add_argument("--out", type=Path, help="output directory (default: src/main/resources/assets/lighto/lighto)")
    parser.add_argument("--namespaces", help="comma separated namespaces; default: every non-minecraft namespace in the dump")
    parser.add_argument("--mode", choices=("merge", "overwrite", "skip"), default="merge",
                        help="merge=new entries only (default), overwrite=replace file, skip=leave existing file alone")
    parser.add_argument("--saturation", type=float, default=DEFAULT_SATURATION_SCALE,
                        help=f"saturation multiplier applied after averaging (default {DEFAULT_SATURATION_SCALE})")
    parser.add_argument("--pick", choices=("particle", "brightest"), default="particle",
                        help="particle=use the model's particle sprite like the in-game editor (default), "
                             "brightest=use the brightest texture the model references")
    parser.add_argument("--verbose", action="store_true", help="print the texture chosen for every block")
    args = parser.parse_args(argv)

    root = Path(__file__).resolve().parent.parent
    minecraft = args.minecraft
    mods = args.mods or (minecraft / "mods" if minecraft else None)
    emission = args.emission or (minecraft / "lighto_light_emission.json" if minecraft else None)
    output = args.out or root / "src" / "main" / "resources" / "assets" / "lighto" / "lighto"

    if not mods or not mods.is_dir():
        parser.error("--mods or --minecraft is required and must point at a directory")
    if not emission or not emission.is_file():
        parser.error("--emission or --minecraft is required and must point at lighto_light_emission.json")

    levels = load_emission(emission)
    grouped: dict[str, list[str]] = defaultdict(list)
    for block_id in levels:
        namespace = block_id.split(":", 1)[0]
        if namespace == "minecraft":
            continue
        grouped[namespace].append(block_id)

    requested = None
    if args.namespaces:
        requested = {name.strip() for name in args.namespaces.split(",") if name.strip()}
        unknown = requested - set(grouped)
        if unknown:
            print(f"no emitting blocks found for: {', '.join(sorted(unknown))}", file=sys.stderr)

    print(f"jars: {mods}")
    print(f"emission: {emission}")
    print(f"output: {output}")

    index = AssetIndex(sorted(mods.glob("*.jar")))
    try:
        for namespace in sorted(grouped):
            if requested is not None and namespace not in requested:
                continue

            target = output / f"{namespace}.json"
            if args.mode == "skip" and target.exists():
                print(f"{namespace}: {target.name} exists, left untouched")
                continue

            blocks = sorted(grouped[namespace])
            colors, skipped = generate_namespace(index, namespace, blocks, args.saturation, args.pick, args.verbose)
            if not colors:
                print(f"{namespace}: nothing usable ({len(blocks)} emitters)")
                continue

            added, total = write_table(output, namespace, colors, args.mode)
            print(f"{namespace}: {len(colors)} generated, {added} added, {total} in {target.name}, {len(skipped)} skipped")
            for line in skipped:
                print(f"    skip {line}")
    finally:
        index.close()

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
