#!/usr/bin/env python3
"""Validate the full 55-round replay pack, accepting one ZIP or four uploadable parts."""

from collections import Counter
import csv
import io
import json
import os
from pathlib import Path
import tempfile
import zipfile

ASSET_DIR = Path("app/src/androidTest/assets/real_aviator")
ARCHIVE = ASSET_DIR / "pr32-55-round-fixtures.zip"
PARTS_DIR = ASSET_DIR / "parts"
PARTS = [PARTS_DIR / f"PR32_55_fixtures_part{index}_of4.zip" for index in range(1, 5)]
ROOT = "pr32_55_round_fixtures/"
EXPECTED_VIDEO_COUNTS = {"A": 10, "B": 4, "C": 41}
MIN_CLIP_BYTES = 20_000


def fail(message: str) -> None:
    print(f"::error::{message}")
    raise SystemExit(1)


def safe_archive_name(name: str) -> bool:
    path = Path(name)
    return (
        bool(name)
        and not name.startswith(("/", "\\"))
        and "\\" not in name
        and ".." not in path.parts
        and not path.is_absolute()
    )


def assemble_parts() -> None:
    missing = [path.as_posix() for path in PARTS if not path.is_file() or path.stat().st_size == 0]
    if missing:
        fail(
            "FULL_55_FIXTURE_PACK_MISSING: either add the complete archive at "
            f"{ARCHIVE.as_posix()} or upload all four smaller ZIP parts to "
            f"{PARTS_DIR.as_posix()}/. Missing: {', '.join(missing)}."
        )

    ASSET_DIR.mkdir(parents=True, exist_ok=True)
    fd, temporary_name = tempfile.mkstemp(prefix="pr32-fixtures-", suffix=".zip", dir=ASSET_DIR)
    os.close(fd)
    temporary_path = Path(temporary_name)
    seen: set[str] = set()
    try:
        with zipfile.ZipFile(temporary_path, "w", allowZip64=True) as merged:
            for part_path in PARTS:
                try:
                    with zipfile.ZipFile(part_path) as part:
                        corrupt = part.testzip()
                        if corrupt:
                            fail(f"Fixture part {part_path.name} has a CRC failure at {corrupt}.")
                        for info in part.infolist():
                            name = info.filename
                            if not safe_archive_name(name):
                                fail(f"Unsafe path in {part_path.name}: {name!r}.")
                            if name in seen:
                                fail(f"Duplicate member across fixture parts: {name}.")
                            seen.add(name)
                            merged.writestr(name, part.read(info), compress_type=zipfile.ZIP_STORED)
                except zipfile.BadZipFile:
                    fail(f"Fixture part is not a valid ZIP: {part_path.as_posix()}.")
        os.replace(temporary_path, ARCHIVE)
    finally:
        if temporary_path.exists():
            temporary_path.unlink()
    print(f"Assembled four fixture ZIP parts into {ARCHIVE.as_posix()} ({ARCHIVE.stat().st_size} bytes).")


if not ARCHIVE.is_file() or ARCHIVE.stat().st_size == 0:
    assemble_parts()

try:
    with zipfile.ZipFile(ARCHIVE) as bundle:
        manifest_path = ROOT + "manifest.json"
        try:
            manifest = json.loads(bundle.read(manifest_path))
        except KeyError:
            fail(f"Full-round fixture archive is missing {manifest_path}.")

        csv_manifest_path = ROOT + "manifest.csv"
        if csv_manifest_path not in bundle.namelist():
            fail(f"Full-round fixture archive is missing {csv_manifest_path}.")

        if not isinstance(manifest, list) or len(manifest) != 55:
            count = len(manifest) if isinstance(manifest, list) else "invalid"
            fail(f"Expected 55 manifest rows; found {count}.")

        try:
            csv_text = bundle.read(csv_manifest_path).decode("utf-8-sig")
            csv_rows = list(csv.DictReader(io.StringIO(csv_text)))
        except (UnicodeDecodeError, csv.Error) as error:
            fail(f"Could not parse {csv_manifest_path}: {error}.")
        if len(csv_rows) != len(manifest):
            fail(
                f"JSON/CSV manifest row count differs: JSON={len(manifest)}, "
                f"CSV={len(csv_rows)}."
            )
        for index, (json_row, csv_row) in enumerate(zip(manifest, csv_rows), start=1):
            for field in ("video_id", "round", "clip", "marker_ms", "marker_uncertainty_ms"):
                if str(json_row.get(field, "")) != str(csv_row.get(field, "")):
                    fail(
                        f"JSON/CSV manifest mismatch at row {index}, field {field}: "
                        f"{json_row.get(field)!r} != {csv_row.get(field)!r}."
                    )

        counts: Counter[str] = Counter()
        rounds_by_video: dict[str, set[int]] = {}
        unique_rounds: set[tuple[str, int]] = set()
        clip_paths: set[str] = set()
        timing_certifiable_count = 0

        for row in manifest:
            if not isinstance(row, dict):
                fail("Fixture manifest rows must be JSON objects.")
            video_id = str(row.get("video_id", ""))
            try:
                round_number = int(row.get("round", -1))
                marker_ms = int(row.get("marker_ms", -1))
                uncertainty_ms = int(row.get("marker_uncertainty_ms", -1))
                duration_ms = round(float(row.get("clip_duration_s", 0.0)) * 1000)
            except (TypeError, ValueError):
                fail(f"Invalid numeric annotation in manifest row: {row!r}.")

            key = (video_id, round_number)
            if video_id not in EXPECTED_VIDEO_COUNTS or round_number < 1:
                fail(f"Unknown video/round annotation: {video_id}-R{round_number}.")
            if key in unique_rounds:
                fail(f"Duplicate round annotation in manifest: {video_id}-R{round_number}.")
            unique_rounds.add(key)
            counts[video_id] += 1
            rounds_by_video.setdefault(video_id, set()).add(round_number)

            if uncertainty_ms < 0 or uncertainty_ms > 5_000:
                fail(
                    f"Invalid marker uncertainty for {video_id}-R{round_number}: "
                    f"{uncertainty_ms}ms."
                )
            if 2 * uncertainty_ms <= (2_000 - 350):
                timing_certifiable_count += 1

            relative = str(row.get("clip", ""))
            relative_path = Path(relative)
            if (
                not relative.startswith("rounds/")
                or not safe_archive_name(relative)
                or relative_path.is_absolute()
            ):
                fail(f"Unsafe or unexpected round clip path: {relative!r}.")
            archive_path = ROOT + relative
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

        expected_rounds = {
            video_id: set(range(1, count + 1))
            for video_id, count in EXPECTED_VIDEO_COUNTS.items()
        }
        if rounds_by_video != expected_rounds:
            fail(
                "Expected consecutive round numbers without gaps for each source; "
                f"found { {key: sorted(value) for key, value in rounds_by_video.items()} }."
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

        if timing_certifiable_count != 55:
            fail(
                "Timing acceptance requires independently precise markers for all 55 rounds; "
                f"found {timing_certifiable_count}/55 within the guaranteed 350–2,000 ms window. "
                "Do not use ±1,000 ms manual timestamps for timing acceptance."
            )

        bad_zip_member = bundle.testzip()
        if bad_zip_member:
            fail(f"Fixture archive CRC validation failed at {bad_zip_member}.")
except zipfile.BadZipFile:
    fail(f"Fixture archive is not a valid ZIP: {ARCHIVE.as_posix()}.")

print(
    "Validated full Aviator fixture pack: 55 unique consecutive rounds "
    "(A=10, B=4, C=41); all 55 MP4 files present and size-checked; "
    f"ZIP CRC clean; {timing_certifiable_count}/55 annotations precise enough "
    "to certify the 350–2,000 ms warning window."
)
