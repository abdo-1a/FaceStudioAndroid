#!/usr/bin/env python3
"""Automated Stage 1 test suite for HWT analyzer, POC builder, and structural verifier."""

from __future__ import annotations

import struct
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

from hwt_analyzer import (
    RLE_ESCAPE,
    analyze_container,
    analyze_hwt,
    decode_rle_bitmap,
)
from hwt_poc_builder import (
    build_minimal_scene_protobuf,
    encode_rle_bitmap,
    pack_container,
    write_poc_hwt,
)
from hwt_verifier import verify_hwt

REAL_SAMPLE = Path(
    "/home/antigravity/upload/2a3ec28d-c3fb-4d21-98e9-1026cc624913/OMA1911.fit5_pro-g0prm0.hwt"
)
REAL_SAMPLE_2 = Path(
    "/home/antigravity/upload/4242c64f-e290-4969-a24f-cc0aa75f91b2/OMA1927.fit5_pro-6jykec.hwt"
)


class TestHwtFoundation(unittest.TestCase):
    @unittest.skipUnless(REAL_SAMPLE.is_file(), "Reference sample OMA1911 not present locally")
    def test_real_sample_passes_structural_verification(self) -> None:
        report = verify_hwt(REAL_SAMPLE)
        self.assertEqual(report.verification_status, "PASS", report.errors)
        self.assertEqual(
            report.install_compatibility_status,
            "UNKNOWN_REQUIRES_SIGNING_OR_THEME_STUDIO",
        )
        self.assertEqual(report.stats["screen"], "HWHD13")
        self.assertEqual(report.stats["container_version"], 2)
        self.assertEqual(report.stats["resource_count"], 51)
        self.assertEqual(report.stats["rle_valid"], 51)

    @unittest.skipUnless(REAL_SAMPLE.is_file(), "Reference sample OMA1911 not present locally")
    def test_real_sample_header_and_references(self) -> None:
        info = analyze_hwt(REAL_SAMPLE)
        c = info["container"]
        h = c["header"]
        self.assertEqual(h["version"], 2)
        self.assertEqual(h["pb_len"], 906)
        self.assertEqual(h["tbl_len"], 408)
        self.assertEqual(h["pay_len"], 673000)
        self.assertEqual(h["actual_size"], 674330)
        self.assertTrue(h["size_matches"])
        self.assertEqual(c["sentinel_hex"], "ffffffffffffffff")
        self.assertEqual(c["missing_resource_refs"], [])
        self.assertEqual(c["unreferenced_resource_ids"], ["001", "015"])

    def test_rle_roundtrip_edge_cases(self) -> None:
        # Includes runs of length 1, 2, 3, 4, 100 and literal pixel equal to RLE_ESCAPE.
        pixels = (
            [0xFF112233] * 1
            + [0xFF445566] * 2
            + [0xFF778899] * 3
            + [0xFF000000] * 4
            + [RLE_ESCAPE] * 1
            + [0xFFABCDEF] * 1
            + [RLE_ESCAPE] * 5
            + [0x36000000] * 83
        )
        self.assertEqual(len(pixels), 100)
        encoded = encode_rle_bitmap(10, 10, pixels)
        w, h, decoded, escapes = decode_rle_bitmap(encoded)
        self.assertEqual((w, h), (10, 10))
        self.assertEqual(decoded, pixels)
        # Expect escapes for: 0xFF000000(4), RLE_ESCAPE(1), RLE_ESCAPE(5), 0x36000000(83)
        self.assertEqual(escapes, 4)

    def test_container_pack_and_analyze_roundtrip(self) -> None:
        res1 = encode_rle_bitmap(4, 4, [0xFF010203] * 16)
        res2 = encode_rle_bitmap(2, 2, [0xFFAA0000, 0xFF00AA00, 0xFF0000AA, 0xFFFFFFFF])
        pb = build_minimal_scene_protobuf("UnitTestFace", bg_res_id="001", preview_res_id="002")
        blob = pack_container(pb, [res1, res2])
        analyzed = analyze_container(blob)
        self.assertTrue(analyzed["header"]["size_matches"])
        self.assertEqual(analyzed["header"]["resource_count"], 2)
        self.assertEqual(analyzed["missing_resource_refs"], [])
        self.assertEqual(analyzed["unreferenced_resource_ids"], [])
        self.assertTrue(all(r["ok"] for r in analyzed["resources"]))

    def test_poc_hwt_builds_and_passes_verifier(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "poc_face.hwt"
            write_poc_hwt(out, title="FaceStudioStage1POC", designer="FaceStudio")
            report = verify_hwt(out)
            self.assertEqual(report.verification_status, "PASS", report.errors)
            self.assertEqual(report.warnings, [])
            self.assertEqual(report.stats["rle_valid"], 1)
            self.assertEqual(report.stats["rle_total"], 1)

    def test_verifier_catches_missing_entry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad = Path(tmp) / "missing.hwt"
            with zipfile.ZipFile(bad, "w") as zf:
                zf.writestr("description.xml", "<HwTheme><title>X</title><screen>HWHD13</screen></HwTheme>")
            report = verify_hwt(bad)
            self.assertEqual(report.verification_status, "FAIL")
            self.assertTrue(any("preview/cover.jpg" in e for e in report.errors))

    def test_verifier_catches_corrupted_header_and_magic(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            poc = Path(tmp) / "poc.hwt"
            write_poc_hwt(poc, title="CorruptTest")
            # Copy and corrupt container payload length
            bad_len = Path(tmp) / "bad_len.hwt"
            with zipfile.ZipFile(poc, "r") as zin, zipfile.ZipFile(bad_len, "w") as zout:
                for item in zin.infolist():
                    data = bytearray(zin.read(item.filename))
                    if item.filename == "com.huawei.watchface":
                        data[8] ^= 0x01  # flip payLen LSB
                    zout.writestr(item, bytes(data))
            r1 = verify_hwt(bad_len)
            self.assertEqual(r1.verification_status, "FAIL")
            self.assertTrue(any("Header size equation failed" in e for e in r1.errors))

            # Copy and corrupt bitmap magic
            bad_magic = Path(tmp) / "bad_magic.hwt"
            with zipfile.ZipFile(poc, "r") as zin, zipfile.ZipFile(bad_magic, "w") as zout:
                for item in zin.infolist():
                    data = bytearray(zin.read(item.filename))
                    if item.filename == "com.huawei.watchface":
                        v, pb_len, tbl_len, pay_len, resv = struct.unpack_from("<HHIII", data, 0)
                        magic_off = 16 + pb_len + tbl_len + 8
                        data[magic_off] ^= 0xFF
                    zout.writestr(item, bytes(data))
            r2 = verify_hwt(bad_magic)
            self.assertEqual(r2.verification_status, "FAIL")
            self.assertTrue(any("Invalid bitmap magic" in e for e in r2.errors))

    @unittest.skipUnless(REAL_SAMPLE_2.is_file(), "Reference sample OMA1927 not present locally")
    def test_second_sample_oma1927_cross_verification(self) -> None:
        report = verify_hwt(REAL_SAMPLE_2)
        self.assertEqual(report.verification_status, "PASS", report.errors)
        self.assertEqual(report.stats["screen"], "HWHD13")
        self.assertEqual(report.stats["container_version"], 2)
        self.assertEqual(report.stats["resource_count"], 58)
        self.assertEqual(report.stats["rle_valid"], 58)

        info = analyze_hwt(REAL_SAMPLE_2)
        c = info["container"]
        self.assertEqual(c["header"]["pb_len"], 1334)
        self.assertEqual(c["header"]["tbl_len"], 464)
        self.assertEqual(c["header"]["pay_len"], 640264)
        self.assertEqual(c["header"]["actual_size"], 642078)
        self.assertTrue(c["header"]["size_matches"])
        self.assertEqual(c["sentinel_hex"], "ffffffffffffffff")
        self.assertEqual(c["missing_resource_refs"], [])
        self.assertEqual(c["unreferenced_resource_ids"], ["001", "005"])

        # Verify analog hour hand (res 055) uses f2=5 with signed int32 x = -23 (two's complement u64).
        pb_tree = c["protobuf_tree"]
        time_group = next(
            g["value"]
            for g in pb_tree
            if g["field"] == 1 and any(f["field"] == 1 and f["value"] == 1 for f in g["value"])
        )
        rotate_widgets = [
            item["value"]
            for item in time_group
            if item["field"] == 5 and any(f["field"] == 2 and f["value"] == 5 for f in item["value"])
        ]
        self.assertEqual(len(rotate_widgets), 3)
        hour_payload = next(f["value"] for f in rotate_widgets[0] if f["field"] == 8)
        self.assertTrue(any(f["field"] == 1 and f["value"] == "055" for f in hour_payload))
        self.assertTrue(any(f["field"] == 6 and f["value"] == 150 for f in hour_payload))
        rect = next(f["value"] for f in hour_payload if f["field"] == 2)
        raw_x = next(f["value"] for f in rect if f["field"] == 1)
        self.assertEqual(raw_x, (1 << 64) - 23)


if __name__ == "__main__":
    unittest.main(verbosity=2)
