#!/usr/bin/env python3
"""POC builder for minimal Huawei Watch Fit 5 Pro (HWHD13) .hwt Binary v2 packages.

Produces a structurally valid .hwt archive from scratch:
- description.xml (HWHD13)
- preview/cover.jpg (816x960 RGB JPEG)
- preview/icon_small.jpg (332x390 RGB JPEG)
- com.huawei.watchface (Binary v2 container with Protobuf scene graph + 0x88882345 RLE bitmaps)

NOTE: Structural validity does NOT imply HarmonyOS 6.1+ sideload installation approval.
"""

from __future__ import annotations

import argparse
import io
import struct
import sys
import xml.sax.saxutils as xml_utils
import zipfile
from pathlib import Path

from hwt_analyzer import CONTAINER_MAGIC, RLE_ESCAPE, SENTINEL, SUPPORTED_VERSION

TARGET_WIDTH = 408
TARGET_HEIGHT = 480
COVER_WIDTH = 816
COVER_HEIGHT = 960
ICON_WIDTH = 332
ICON_HEIGHT = 390


def encode_rle_bitmap(width: int, height: int, pixels_argb: list[int]) -> bytes:
    """Encode straight 32-bit ARGB (0xAARRGGBB) pixels into Huawei 0x88882345 RLE format.

    Observed sample rule (OMA1911): runs of length >= 4 use escape (0x23456789, color, count).
    A literal pixel equal to 0x23456789 is ALWAYS escaped even if count < 4.
    """
    expected = width * height
    if len(pixels_argb) != expected:
        raise ValueError(f"Expected {expected} pixels for {width}x{height}, got {len(pixels_argb)}")
    out = bytearray(struct.pack("<IHH", CONTAINER_MAGIC, width, height))
    i = 0
    while i < expected:
        color = pixels_argb[i] & 0xFFFFFFFF
        run_end = i + 1
        while run_end < expected and (pixels_argb[run_end] & 0xFFFFFFFF) == color:
            run_end += 1
        run_len = run_end - i
        if run_len >= 4 or color == RLE_ESCAPE:
            out.extend(struct.pack("<III", RLE_ESCAPE, color, run_len))
        else:
            for _ in range(run_len):
                out.extend(struct.pack("<I", color))
        i = run_end
    return bytes(out)


def _encode_varint(value: int) -> bytes:
    if value < 0:
        raise ValueError("Varint must be non-negative")
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def _pb_varint(field_num: int, value: int) -> bytes:
    return _encode_varint((field_num << 3) | 0) + _encode_varint(value)


def _pb_bytes(field_num: int, payload: bytes) -> bytes:
    return _encode_varint((field_num << 3) | 2) + _encode_varint(len(payload)) + payload


def _pb_str(field_num: int, text: str) -> bytes:
    return _pb_bytes(field_num, text.encode("utf-8"))


def build_minimal_scene_protobuf(
    title: str,
    title_cn: str | None = None,
    bg_res_id: str = "001",
    preview_res_id: str | None = None,
) -> bytes:
    """Build a minimal Protobuf scene graph matching OMA1911 Group 0 wire layout.

    Group 0 (Background):
      f1 = 0 (group id)
      f2 = 0
      f4 = preview_res_id (optional, matches OMA1911 where f4='003')
      f5 = { f1=0, f2=1 (single static image), f4={ f1=bg_res_id, f2={f1=0, f2=0}, f5=0 } }
    Root:
      f1 = group0
      f2 = title
      f3 = title_cn
    """
    pos_msg = _pb_varint(1, 0) + _pb_varint(2, 0)
    image_payload = _pb_str(1, bg_res_id) + _pb_bytes(2, pos_msg) + _pb_varint(5, 0)
    widget_msg = _pb_varint(1, 0) + _pb_varint(2, 1) + _pb_bytes(4, image_payload)

    group0 = _pb_varint(1, 0) + _pb_varint(2, 0)
    if preview_res_id is not None:
        group0 += _pb_str(4, preview_res_id)
    group0 += _pb_bytes(5, widget_msg)

    cn = title_cn if title_cn is not None else title
    return _pb_bytes(1, group0) + _pb_str(2, title) + _pb_str(3, cn)


def pack_container(pb_bytes: bytes, rle_resources: list[bytes]) -> bytes:
    """Pack Protobuf scene graph and RLE bitmap resources into Binary v2 container."""
    table = bytearray()
    payload = bytearray(SENTINEL)
    for blob in rle_resources:
        rel_offset = len(payload)
        table.extend(struct.pack("<II", rel_offset, len(blob)))
        payload.extend(blob)
    header = struct.pack(
        "<HHIII",
        SUPPORTED_VERSION,
        len(pb_bytes),
        len(table),
        len(payload),
        0,
    )
    return header + pb_bytes + bytes(table) + bytes(payload)


def build_description_xml(
    title: str,
    designer: str = "FaceStudio",
    version: str = "1.0.0",
    screen: str = "HWHD13",
) -> bytes:
    t = xml_utils.escape(title)
    d = xml_utils.escape(designer)
    v = xml_utils.escape(version)
    s = xml_utils.escape(screen)
    xml = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        "<HwTheme>\n"
        f"  <title>{t}</title>\n"
        f"  <title-cn>{t}</title-cn>\n"
        f"  <author>{d}</author>\n"
        f"  <designer>{d}</designer>\n"
        f"  <screen>{s}</screen>\n"
        f"  <version>{v}</version>\n"
        "  <font>Default</font>\n"
        "  <font-cn>默认</font-cn>\n"
        "</HwTheme>\n"
    )
    return xml.encode("utf-8")


def _generate_sample_argb(width: int = TARGET_WIDTH, height: int = TARGET_HEIGHT) -> list[int]:
    """Generate a clean dark watchface background with a subtle cyan accent ring."""
    cx = width / 2.0
    cy = height / 2.0
    pixels: list[int] = [0xFF0A0E14] * (width * height)
    for y in range(height):
        dy = y - cy
        row = y * width
        for x in range(width):
            dx = x - cx
            dist = (dx * dx + dy * dy) ** 0.5
            if 158 <= dist <= 166:
                pixels[row + x] = 0xFF00D4FF
            elif 146 <= dist <= 148:
                pixels[row + x] = 0xFF1F3347
            elif dist < 146:
                pixels[row + x] = 0xFF101722
    return pixels


def _render_jpeg_from_argb(
    width: int, height: int, pixels_argb: list[int], out_w: int, out_h: int
) -> bytes:
    from PIL import Image

    raw = bytearray(width * height * 4)
    for i, argb in enumerate(pixels_argb):
        off = i * 4
        raw[off] = (argb >> 16) & 0xFF
        raw[off + 1] = (argb >> 8) & 0xFF
        raw[off + 2] = argb & 0xFF
        raw[off + 3] = (argb >> 24) & 0xFF
    img = Image.frombytes("RGBA", (width, height), bytes(raw)).convert("RGB")
    resized = img.resize((out_w, out_h), Image.Resampling.LANCZOS)
    buf = io.BytesIO()
    resized.save(buf, format="JPEG", quality=92)
    return buf.getvalue()


def write_poc_hwt(
    output_path: Path,
    title: str = "FaceStudioPOC",
    designer: str = "FaceStudio",
    pixels_argb: list[int] | None = None,
) -> Path:
    pixels = pixels_argb if pixels_argb is not None else _generate_sample_argb()
    bg_rle = encode_rle_bitmap(TARGET_WIDTH, TARGET_HEIGHT, pixels)
    pb = build_minimal_scene_protobuf(title=title, bg_res_id="001", preview_res_id="001")
    container = pack_container(pb, [bg_rle])
    desc_xml = build_description_xml(title=title, designer=designer)
    cover_jpg = _render_jpeg_from_argb(TARGET_WIDTH, TARGET_HEIGHT, pixels, COVER_WIDTH, COVER_HEIGHT)
    icon_jpg = _render_jpeg_from_argb(TARGET_WIDTH, TARGET_HEIGHT, pixels, ICON_WIDTH, ICON_HEIGHT)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("description.xml", desc_xml)
        zf.writestr("preview/cover.jpg", cover_jpg)
        zf.writestr("preview/icon_small.jpg", icon_jpg)
        zf.writestr("com.huawei.watchface", container)
    return output_path


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Build a minimal HWHD13 .hwt POC archive")
    parser.add_argument("output", type=Path, help="Output .hwt file path")
    parser.add_argument("--title", default="FaceStudioPOC", help="Watchface title")
    parser.add_argument("--designer", default="FaceStudio", help="Designer name")
    args = parser.parse_args(argv)
    out = write_poc_hwt(args.output, title=args.title, designer=args.designer)
    print(f"Wrote POC HWT: {out} ({out.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
