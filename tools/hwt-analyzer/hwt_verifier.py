#!/usr/bin/env python3
"""Structural verifier for Huawei Watch Fit 5 Pro (HWHD13) .hwt packages.

Enforces Roadmap §2.6 separation:
- VerificationStatus: PASS / FAIL (structural integrity of the archive and container)
- InstallCompatibilityStatus: UNKNOWN_REQUIRES_SIGNING_OR_THEME_STUDIO
  (structural validity never implies device installability on HarmonyOS 6.1+)
"""

from __future__ import annotations

import argparse
import json
import sys
import xml.etree.ElementTree as ET
import zipfile
from dataclasses import dataclass, field, asdict
from pathlib import Path

from hwt_analyzer import (
    HEADER_SIZE,
    SENTINEL,
    SUPPORTED_VERSION,
    collect_referenced_resource_ids,
    decode_protobuf,
    decode_rle_bitmap,
    parse_header,
    parse_jpeg_info,
    parse_resource_table,
)

REQUIRED_ENTRIES = (
    "description.xml",
    "preview/cover.jpg",
    "preview/icon_small.jpg",
    "com.huawei.watchface",
)
EXPECTED_SCREEN = "HWHD13"
EXPECTED_PREVIEW_SIZES = {
    "preview/cover.jpg": (816, 960),
    "preview/icon_small.jpg": (332, 390),
}


@dataclass
class VerificationReport:
    file: str
    verification_status: str = "PASS"
    install_compatibility_status: str = "UNKNOWN_REQUIRES_SIGNING_OR_THEME_STUDIO"
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)
    stats: dict[str, object] = field(default_factory=dict)

    def add_error(self, message: str) -> None:
        self.errors.append(message)
        self.verification_status = "FAIL"

    def add_warning(self, message: str) -> None:
        self.warnings.append(message)


def verify_hwt(hwt_path: Path) -> VerificationReport:
    report = VerificationReport(file=str(hwt_path))
    if not hwt_path.is_file():
        report.add_error(f"File does not exist: {hwt_path}")
        return report

    try:
        zf = zipfile.ZipFile(hwt_path, "r")
    except zipfile.BadZipFile as exc:
        report.add_error(f"Invalid ZIP archive: {exc}")
        return report

    with zf:
        names = set(zf.namelist())
        for req in REQUIRED_ENTRIES:
            if req not in names:
                report.add_error(f"Missing required ZIP entry: {req}")
        if report.errors:
            return report

        # 1. Verify description.xml
        try:
            root = ET.fromstring(zf.read("description.xml").decode("utf-8"))
            tags = {child.tag: (child.text or "").strip() for child in root}
            if root.tag != "HwTheme":
                report.add_error(f"description.xml root tag must be HwTheme, got {root.tag}")
            if not tags.get("title"):
                report.add_error("description.xml missing non-empty <title>")
            if tags.get("screen") != EXPECTED_SCREEN:
                report.add_error(
                    f"description.xml <screen> must be {EXPECTED_SCREEN}, got {tags.get('screen')!r}"
                )
            report.stats["title"] = tags.get("title", "")
            report.stats["screen"] = tags.get("screen", "")
        except Exception as exc:
            report.add_error(f"Failed to parse description.xml: {exc}")

        # 2. Verify preview JPEGs
        for preview_name, (exp_w, exp_h) in EXPECTED_PREVIEW_SIZES.items():
            info = parse_jpeg_info(zf.read(preview_name), preview_name)
            if not info.valid_soi or info.error:
                report.add_error(f"{preview_name} invalid JPEG: {info.error or 'missing SOI'}")
            else:
                if (info.width, info.height) != (exp_w, exp_h):
                    report.add_error(
                        f"{preview_name} dimensions {info.width}x{info.height} != expected {exp_w}x{exp_h}"
                    )
                if info.components != 3:
                    report.add_error(
                        f"{preview_name} expected 3-channel RGB JPEG, got {info.components} components"
                    )

        # 3. Verify binary container
        data = zf.read("com.huawei.watchface")
        try:
            header = parse_header(data)
        except ValueError as exc:
            report.add_error(str(exc))
            return report

        if header.version != SUPPORTED_VERSION:
            report.add_error(f"Unsupported container version: {header.version} (expected {SUPPORTED_VERSION})")
        if not header.size_matches:
            report.add_error(
                f"Header size equation failed: 16 + {header.pb_len} + {header.tbl_len} + {header.pay_len} "
                f"= {header.expected_size} != actual {header.actual_size}"
            )
        if header.reserved != 0:
            report.add_warning(f"Header reserved field is non-zero: {header.reserved}")
        if header.tbl_len % 8 != 0:
            report.add_error(f"Resource table length {header.tbl_len} not divisible by 8")

        report.stats["container_version"] = header.version
        report.stats["container_size"] = header.actual_size
        report.stats["resource_count"] = header.resource_count

        if not header.size_matches or header.tbl_len % 8 != 0:
            return report

        # 4. Verify Protobuf wire integrity
        pb_bytes = data[HEADER_SIZE : HEADER_SIZE + header.pb_len]
        try:
            decode_protobuf(pb_bytes)
            refs = collect_referenced_resource_ids(pb_bytes)
        except ValueError as exc:
            report.add_error(f"Invalid Protobuf scene graph: {exc}")
            refs = set()

        # 5. Verify sentinel, table contiguity, and every RLE bitmap
        tbl_off = HEADER_SIZE + header.pb_len
        pay_off = tbl_off + header.tbl_len
        if data[pay_off : pay_off + 8] != SENTINEL:
            report.add_error(
                f"Missing payload sentinel 0xFF*8 at offset 0x{pay_off:x}, got {data[pay_off:pay_off+8].hex()}"
            )

        entries = parse_resource_table(data, header)
        expected_rel = len(SENTINEL)
        valid_rle = 0
        for idx, (rel_off, byte_sz) in enumerate(entries):
            rid = f"{idx + 1:03d}"
            if rel_off != expected_rel:
                report.add_warning(
                    f"Resource {rid} relative offset {rel_off} != contiguous expected {expected_rel}"
                )
            abs_off = pay_off + rel_off
            if abs_off + byte_sz > len(data):
                report.add_error(f"Resource {rid} extends beyond end of container")
                continue
            chunk = data[abs_off : abs_off + byte_sz]
            try:
                decode_rle_bitmap(chunk)
                valid_rle += 1
            except ValueError as exc:
                report.add_error(f"Resource {rid} RLE decode failed: {exc}")
            expected_rel = rel_off + byte_sz

        if expected_rel != header.pay_len:
            report.add_warning(
                f"Payload end {expected_rel} != header.pay_len {header.pay_len}"
            )

        all_ids = {f"{i + 1:03d}" for i in range(header.resource_count)}
        missing_refs = sorted(refs - all_ids)
        unreferenced = sorted(all_ids - refs)
        if missing_refs:
            report.add_error(f"Protobuf references missing resource IDs: {missing_refs}")
        if unreferenced:
            report.add_warning(f"Unreferenced resources in payload: {unreferenced}")

        report.stats["rle_valid"] = valid_rle
        report.stats["rle_total"] = header.resource_count
        report.stats["referenced_count"] = len(refs)

    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify structural integrity of a HWHD13 .hwt package")
    parser.add_argument("hwt_file", type=Path, help="Path to .hwt file")
    parser.add_argument("--json", action="store_true", help="Output JSON report")
    args = parser.parse_args(argv)

    report = verify_hwt(args.hwt_file)
    if args.json:
        print(json.dumps(asdict(report), ensure_ascii=False, indent=2))
    else:
        print(f"File: {report.file}")
        print(f"VerificationStatus: {report.verification_status}")
        print(f"InstallCompatibilityStatus: {report.install_compatibility_status}")
        print(f"Stats: {json.dumps(report.stats, ensure_ascii=False)}")
        if report.warnings:
            print("Warnings:")
            for w in report.warnings:
                print(f"  - {w}")
        if report.errors:
            print("Errors:")
            for e in report.errors:
                print(f"  - {e}")
    return 0 if report.verification_status == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
