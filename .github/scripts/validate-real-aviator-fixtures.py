#!/usr/bin/env python3
"""Fail fast unless the complete, uncorrupted 55-round replay pack is committed."""

from collections import Counter
import json
from pathlib import Path
import sys
import zipfile

ARCHIVE = Path("app/src/androidTest/assets/real_aviator/pr32-55-round-fixtures.zip")
ROOT = "pr32_55_round_fixtures/"
EXPECTED_VIDEO_COUNTS = {"A": 10, "B": 4, "C": 41}
MIN_CLIP_BYTES = 20_000


def fail(message: str) -> None:
    print(f"::error::{message}")
    raise SystemExit(1)


if not ARCHIVE.is_file() or ARCHIVE.stat().st_size == 0:
    fail(
        "FULL_55_FIXTURE_PACK_MISSING: add the complete 26.8 MB "
        f"round fixture archive at {ARCHIVE.as_posix()}. "
        "CI will not downgrade to the one-clip smoke test."
    )

try:
    with zipfile.ZipFile(ARCHIVE) as bundle:
        manifest_path = ROOT + "manifest.json"
        try:
            manifest = json.loads(bundle.read(manifest_path))
        except KeyError:
            fail(f"Full-round fixture archive is missing {manifest_path}.")

        if not isinstance(manifest, list) or len(manifest) != 55:
            fail(f"Expected 55 manifest rows; found {len(manifest) if isinstance(manifest, list) else 'invalid'}.")

        counts = Counter()
        unique_rounds = set()
        clip_paths = set()

        for row in manifest:
            video_id = str(row.get("video_id", ""))
            round_number = int(row.get("round", -1))
            key = (video_id, round_number)
            if key in unique_rounds:
                fail(f"Duplicate round annotation in manifest: {video_id}-R{round_number}.")
            unique_rounds.add(key)
            counts[video_id] += 1

            relative = str(row.get("clip", ""))
            archive_path = ROOT + relative
            if not relative.startswith("rounds/") or ".." in Path(relative).parts:
                fail(f"Unsafe or unexpected round clip path: {relative!r}.")
            if archive_path in clip_paths:
                fail(f"Duplicate clip reference in manifest: {archive_path}.")
            clip_paths.add(archive_path)

            try:
                info = bundle.getinfo(archive_path)
            except KeyError:
                fail(f"Missing round MP4 in fixture archive: {archive_path}.")
            if info.file_size < MIN_CLIP_BYTES:
                fail(
                    f"Fixture {archive_path} is only {info.file_size} bytes; "
                    f"minimum is {MIN_CLIP_BYTES}. A tiny/near-black clip is not valid evidence."
                )

            marker_ms = int(row.get("marker_ms", -1))
            duration_ms = round(float(row.get("clip_duration_s", 0.0)) * 1000)
            if marker_ms < 0 or duration_ms < marker_ms + 1_200:
                fail(
                    f"Invalid marker/duration for {video_id}-R{round_number}: "
                    f"marker={marker_ms}ms, duration={duration_ms}ms."
                )

        if dict(counts) != EXPECTED_VIDEO_COUNTS:
            fail(
                "Expected source distribution A=10, B=4, C=41; "
                f"found {dict(counts)}."
            )

        mp4_entries = {
            name for name in bundle.namelist()
            if name.startswith(ROOT + "rounds/") and name.lower().endswith(".mp4")
        }
        if len(mp4_entries) != 55 or mp4_entries != clip_paths:
            fail(
                f"Expected exactly 55 unique round MP4 files; "
                f"manifest references {len(clip_paths)}, archive contains {len(mp4_entries)}."
            )

        bad_zip_member = bundle.testzip()
        if bad_zip_member:
            fail(f"Fixture archive CRC validation failed at {bad_zip_member}.")

except zipfile.BadZipFile:
    fail(f"Fixture archive is not a valid ZIP: {ARCHIVE.as_posix()}.")

print(
    "Validated full Aviator fixture pack: 55 unique rounds "
    "(A=10, B=4, C=41); all MP4 files present, size-checked and ZIP CRC-checked."
)
