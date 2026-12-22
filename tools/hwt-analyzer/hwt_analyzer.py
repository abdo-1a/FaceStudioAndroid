#!/usr/bin/env python3
"""Analyzer for Huawei Watch Fit 5 Pro (HWHD13) .hwt Binary v2 packages.

Pure Python 3.12 standard library for all binary parsing. Optional Pillow
support is used only when inspecting/exporting JPEG preview images or PNGs.
"""

from __future__ import annotations

import argparse
import json
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile
from dataclasses import dataclass, asdict
from pathlib import Path
from typing import Any

CONTAINER_MAGIC = 0x88882345
RLE_ESCAPE = 0x23456789
HEADER_SIZE = 16
SENTINEL = b"\xFF" * 8
SUPPORTED_VERSION = 2

RES_ID_RE = re.compile(r"^\d{3}$")


@dataclass
class HeaderInfo:
    version: int
    pb_len: int
    tbl_len: int
    pay_len: int
    reserved: int
    resource_count: int
    actual_size: int
    expected_size: int

    @property
    def size_matches(self) -> bool:
        return self.actual_size == self.expected_size


@dataclass
class ResourceInfo:
    resource_id: str
    index: int
    rel_offset: int
    byte_size: int
    magic: int
    width: int
    height: int
    decoded_pixels: int
    rle_escape_count: int
    ok: bool
    error: str | None = None


@dataclass
class JpegInfo:
    path: str
    byte_size: int
    valid_soi: bool
    width: int | None = None
    height: int | None = None
    components: int | None = None
    precision: int | None = None
    error: str | None = None


def parse_jpeg_info(data: bytes, path: str = "") -> JpegInfo:
    if len(data) < 4 or data[:2] != b"\xFF\xD8":
        return JpegInfo(path=path, byte_size=len(data), valid_soi=False, error="Missing JPEG SOI marker")
    i = 2
    n = len(data)
    while i < n:
        if data[i] != 0xFF:
            i += 1
            continue
        while i < n and data[i] == 0xFF:
            i += 1
        if i >= n:
            break
        marker = data[i]
        i += 1
        if marker in (0xD8, 0xD9, 0x01) or (0xD0 <= marker <= 0xD7):
            continue
        if i + 2 > n:
            break
        seg_len = struct.unpack_from(">H", data, i)[0]
        if seg_len < 2 or i + seg_len > n:
            return JpegInfo(path=path, byte_size=len(data), valid_soi=True, error="Truncated JPEG segment")
        if marker in (0xC0, 0xC1, 0xC2):
            if seg_len < 8:
                return JpegInfo(path=path, byte_size=len(data), valid_soi=True, error="Invalid SOF segment")
            prec, height, width, comps = struct.unpack_from(">BHHB", data, i + 2)
            return JpegInfo(
                path=path,
                byte_size=len(data),
                valid_soi=True,
                width=width,
                height=height,
                components=comps,
                precision=prec,
            )
        i += seg_len
    return JpegInfo(path=path, byte_size=len(data), valid_soi=True, error="No SOF marker found")


def read_varint(buf: bytes, pos: int, end: int) -> tuple[int, int]:
    value = 0
    shift = 0
    while pos < end:
        b = buf[pos]
        pos += 1
        value |= (b & 0x7F) << shift
        if not (b & 0x80):
            return value, pos
        shift += 7
        if shift > 63:
            raise ValueError(f"Varint overflow at offset {pos}")
    raise ValueError(f"Truncated varint at offset {pos}")


def decode_protobuf(buf: bytes, start: int = 0, end: int | None = None) -> list[tuple[int, str, Any]]:
    if end is None:
        end = len(buf)
    pos = start
    fields: list[tuple[int, str, Any]] = []
    while pos < end:
        tag, pos = read_varint(buf, pos, end)
        field_num = tag >> 3
        wire_type = tag & 0x07
        if field_num == 0:
            raise ValueError(f"Invalid field number 0 at offset {pos}")
        if wire_type == 0:
            val, pos = read_varint(buf, pos, end)
            fields.append((field_num, "varint", val))
        elif wire_type == 1:
            if pos + 8 > end:
                raise ValueError(f"Truncated fixed64 at offset {pos}")
            val = struct.unpack_from("<Q", buf, pos)[0]
            pos += 8
            fields.append((field_num, "fixed64", val))
        elif wire_type == 2:
            length, pos = read_varint(buf, pos, end)
            if pos + length > end:
                raise ValueError(f"Truncated bytes field at offset {pos}")
            fields.append((field_num, "bytes", buf[pos : pos + length]))
            pos += length
        elif wire_type == 5:
            if pos + 4 > end:
                raise ValueError(f"Truncated fixed32 at offset {pos}")
            val = struct.unpack_from("<I", buf, pos)[0]
            pos += 4
            fields.append((field_num, "fixed32", val))
        else:
            raise ValueError(f"Unsupported wire type {wire_type} at offset {pos}")
    return fields


def _try_decode_nested(data: bytes) -> list[tuple[int, str, Any]] | None:
    if not data:
        return None
    try:
        items = decode_protobuf(data)
    except ValueError:
        return None
    if items and all(1 <= f <= 200 for f, _, _ in items):
        return items
    return None


def protobuf_to_jsonable(buf: bytes) -> list[dict[str, Any]]:
    result: list[dict[str, Any]] = []
    for fnum, wtype, val in decode_protobuf(buf):
        if wtype == "bytes":
            if len(val) == 0:
                result.append({"field": fnum, "type": "empty"})
            elif all(32 <= b < 127 for b in val):
                result.append({"field": fnum, "type": "string", "value": val.decode("ascii")})
            else:
                nested = _try_decode_nested(val)
                if nested is not None:
                    result.append({"field": fnum, "type": "message", "value": protobuf_to_jsonable(val)})
                else:
                    try:
                        text = val.decode("utf-8")
                        if all(ch.isprintable() for ch in text):
                            result.append({"field": fnum, "type": "utf8", "value": text})
                            continue
                    except UnicodeDecodeError:
                        pass
                    result.append({"field": fnum, "type": "bytes", "hex": val.hex()})
        else:
            result.append({"field": fnum, "type": wtype, "value": val})
    return result


def collect_referenced_resource_ids(buf: bytes) -> set[str]:
    refs: set[str] = set()
    for _fnum, wtype, val in decode_protobuf(buf):
        if wtype != "bytes" or not val:
            continue
        if len(val) == 3 and all(48 <= b <= 57 for b in val):
            text = val.decode("ascii")
            if RES_ID_RE.match(text):
                refs.add(text)
                continue
        nested = _try_decode_nested(val)
        if nested is not None:
            refs.update(collect_referenced_resource_ids(val))
    return refs


def parse_header(data: bytes) -> HeaderInfo:
    if len(data) < HEADER_SIZE:
        raise ValueError(f"Container too small: {len(data)} bytes (< {HEADER_SIZE})")
    version, pb_len, tbl_len, pay_len, reserved = struct.unpack_from("<HHIII", data, 0)
    expected = HEADER_SIZE + pb_len + tbl_len + pay_len
    return HeaderInfo(
        version=version,
        pb_len=pb_len,
        tbl_len=tbl_len,
        pay_len=pay_len,
        reserved=reserved,
        resource_count=tbl_len // 8,
        actual_size=len(data),
        expected_size=expected,
    )


def decode_rle_bitmap(chunk: bytes) -> tuple[int, int, list[int], int]:
    """Decode a 0x88882345 RLE bitmap chunk into straight ARGB u32 pixels.

    Returns (width, height, pixels_argb, escape_count).
    """
    if len(chunk) < 8:
        raise ValueError(f"RLE chunk too short: {len(chunk)} bytes")
    magic, width, height = struct.unpack_from("<IHH", chunk, 0)
    if magic != CONTAINER_MAGIC:
        raise ValueError(f"Invalid bitmap magic: 0x{magic:08x} (expected 0x{CONTAINER_MAGIC:08x})")
    expected_pixels = width * height
    pos = 8
    pixels: list[int] = []
    escapes = 0
    end = len(chunk)
    while pos + 4 <= end:
        word = struct.unpack_from("<I", chunk, pos)[0]
        pos += 4
        if word == RLE_ESCAPE:
            if pos + 8 > end:
                raise ValueError(f"Truncated RLE escape at byte {pos}/{end}")
            color, count = struct.unpack_from("<II", chunk, pos)
            pos += 8
            if count == 0 or len(pixels) + count > expected_pixels:
                raise ValueError(
                    f"Invalid RLE run count={count} at pixel {len(pixels)}/{expected_pixels}"
                )
            pixels.extend([color] * count)
            escapes += 1
        else:
            pixels.append(word)
    if pos != end:
        raise ValueError(f"Trailing bytes in RLE chunk: {end - pos}")
    if len(pixels) != expected_pixels:
        raise ValueError(f"Pixel count mismatch: decoded={len(pixels)} expected={expected_pixels}")
    return width, height, pixels, escapes


def parse_resource_table(data: bytes, header: HeaderInfo) -> list[tuple[int, int]]:
    if header.tbl_len % 8 != 0:
        raise ValueError(f"Resource table length {header.tbl_len} is not a multiple of 8")
    tbl_off = HEADER_SIZE + header.pb_len
    if tbl_off + header.tbl_len > len(data):
        raise ValueError("Resource table extends past end of container")
    return [
        struct.unpack_from("<II", data, tbl_off + i * 8)
        for i in range(header.resource_count)
    ]


def analyze_container(data: bytes) -> dict[str, Any]:
    header = parse_header(data)
    pb_bytes = data[HEADER_SIZE : HEADER_SIZE + header.pb_len]
    tbl_off = HEADER_SIZE + header.pb_len
    pay_off = tbl_off + header.tbl_len
    sentinel_hex = data[pay_off : pay_off + 8].hex() if pay_off + 8 <= len(data) else ""
    entries = parse_resource_table(data, header)
    resources: list[ResourceInfo] = []
    for idx, (rel_off, byte_sz) in enumerate(entries):
        rid = f"{idx + 1:03d}"
        abs_off = pay_off + rel_off
        if abs_off + byte_sz > len(data):
            resources.append(
                ResourceInfo(rid, idx, rel_off, byte_sz, 0, 0, 0, 0, 0, False, "Out of bounds")
            )
            continue
        chunk = data[abs_off : abs_off + byte_sz]
        magic = struct.unpack_from("<I", chunk, 0)[0] if len(chunk) >= 4 else 0
        try:
            w, h, px, esc = decode_rle_bitmap(chunk)
            resources.append(ResourceInfo(rid, idx, rel_off, byte_sz, magic, w, h, len(px), esc, True))
        except ValueError as exc:
            w, h = struct.unpack_from("<HH", chunk, 4) if len(chunk) >= 8 else (0, 0)
            resources.append(ResourceInfo(rid, idx, rel_off, byte_sz, magic, w, h, 0, 0, False, str(exc)))

    pb_tree = protobuf_to_jsonable(pb_bytes)
    refs = sorted(collect_referenced_resource_ids(pb_bytes))
    all_ids = {r.resource_id for r in resources}
    unreferenced = sorted(all_ids - set(refs))
    missing_refs = sorted(set(refs) - all_ids)

    return {
        "header": {**asdict(header), "size_matches": header.size_matches},
        "sentinel_hex": sentinel_hex,
        "protobuf_bytes_len": len(pb_bytes),
        "protobuf_tree": pb_tree,
        "referenced_resource_ids": refs,
        "unreferenced_resource_ids": unreferenced,
        "missing_resource_refs": missing_refs,
        "resources": [asdict(r) for r in resources],
    }


def parse_description_xml(raw: bytes) -> dict[str, str]:
    root = ET.fromstring(raw.decode("utf-8"))
    return {child.tag: (child.text or "").strip() for child in root}


def analyze_hwt(hwt_path: Path) -> dict[str, Any]:
    with zipfile.ZipFile(hwt_path, "r") as zf:
        entries = [
            {
                "filename": info.filename,
                "file_size": info.file_size,
                "compress_size": info.compress_size,
                "compress_type": info.compress_type,
            }
            for info in zf.infolist()
        ]
        names = set(zf.namelist())
        description = parse_description_xml(zf.read("description.xml")) if "description.xml" in names else {}
        previews = {}
        for preview_name in ("preview/cover.jpg", "preview/icon_small.jpg"):
            if preview_name in names:
                previews[preview_name] = asdict(parse_jpeg_info(zf.read(preview_name), preview_name))
        container = (
            analyze_container(zf.read("com.huawei.watchface"))
            if "com.huawei.watchface" in names
            else None
        )
    return {
        "file": str(hwt_path),
        "file_size": hwt_path.stat().st_size,
        "zip_entries": entries,
        "description": description,
        "previews": previews,
        "container": container,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Analyze a Huawei Watch Fit 5 Pro (.hwt) package")
    parser.add_argument("hwt_file", type=Path, help="Path to .hwt archive")
    parser.add_argument("--json", action="store_true", help="Output full JSON report")
    parser.add_argument("--dump-pb", action="store_true", help="Print decoded Protobuf scene tree")
    args = parser.parse_args(argv)

    report = analyze_hwt(args.hwt_file)
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 0

    print(f"File: {report['file']} ({report['file_size']} bytes)")
    print("ZIP entries:", ", ".join(e["filename"] for e in report["zip_entries"]))
    print("Description:", json.dumps(report["description"], ensure_ascii=False))
    for k, v in report["previews"].items():
        print(f"Preview {k}: {v['width']}x{v['height']} comps={v['components']} ({v['byte_size']} bytes)")
    c = report["container"]
    if c:
        h = c["header"]
        print(
            f"Container v{h['version']}: pbLen={h['pb_len']}, tblLen={h['tbl_len']} (N={h['resource_count']}), "
            f"payLen={h['pay_len']}, reserved={h['reserved']}, sizeMatch={h['size_matches']}"
        )
        ok_cnt = sum(1 for r in c["resources"] if r["ok"])
        print(f"Sentinel: {c['sentinel_hex']}")
        print(f"RLE resources OK: {ok_cnt}/{len(c['resources'])}")
        print(f"Referenced IDs ({len(c['referenced_resource_ids'])}): unreferenced={c['unreferenced_resource_ids']}, missing={c['missing_resource_refs']}")
        if args.dump_pb:
            print("Protobuf Scene Graph:")
            print(json.dumps(c["protobuf_tree"], ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
