#!/usr/bin/env python3
"""Summarize N-Link USB windows. Use a separate, time-trimmed app log per run."""
import argparse
import json
import math
from pathlib import Path
import re
from statistics import median

EVENT = re.compile(r"(?:^|\s)(usb_lv_window|usb_photo_gap|usb_next_photo|photo_publish|usb_batch_rate|"
                   r"usb_timing|usb_detach|usb_monitor_lost|usb_capture_scan|usb_publish_stage)\s")
STAGE = re.compile(r"\bstage=(enum_granted|enum_no_grant|grant_ready|grant_result_yes|grant_result_no|"
                   r"explicit_request|grant_still_absent|open_ptp|ptp_ready|connected|start_lv|first_frame|"
                   r"first_decoded|stable_33|stable_50|stable_66|recipe|prepare|media)\b")
FIELD = re.compile(r"\b(\w+)=(-?\d+|true|false)\b")


def ratio(num, den):
    return round(num / den, 3) if den else None


def summarize(lines):
    active, gaps, saves, batches, staged = [], [], [], [], []
    timing = []
    stage_ms = {key: [] for key in ("scan_direct", "scan_fallback", "prepare", "recipe", "media")}
    detachments, lost_sessions = [], []
    background = 0
    for line in lines:
        event = EVENT.search(line)
        if event is None:
            continue
        fields = dict(FIELD.findall(line[event.end():]))
        nums = {k: int(v) for k, v in fields.items() if v not in ("true", "false")}
        name = event.group(1)
        if name == "usb_timing" and "ms" in nums:
            match = STAGE.search(line[event.end():])
            if match:
                timing.append({"attempt": nums.get("attempt"), "stage": match.group(1),
                               "enum": nums.get("enum_id"), "session": nums.get("session"),
                               "ms": nums["ms"], "delta_ms": nums.get("delta_ms")})
        elif name == "usb_detach":
            detachments.append({"enum": nums.get("enum_id"), "session": nums.get("session"),
                                "preview": fields.get("preview")})
        elif name == "usb_monitor_lost":
            lost_sessions.append(nums.get("session"))
        elif name == "usb_capture_scan" and "ms" in nums:
            stage_ms["scan_fallback" if fields.get("fallback") == "true" else "scan_direct"].append(nums["ms"])
        elif name == "usb_publish_stage" and "ms" in nums:
            match = STAGE.search(line[event.end():])
            if match and match.group(1) in stage_ms:
                stage_ms[match.group(1)].append(nums["ms"])
        elif name == "usb_lv_window" and "ms" in nums and "frames" in nums:
            if fields.get("idle") == "true":
                background += 1
            elif fields.get("idle") == "false":
                active.append(nums)
        elif name == "usb_photo_gap" and "ms" in nums:
            gaps.append(nums["ms"])
        elif name == "usb_next_photo" and "bytes" in nums:
            staged.append(nums["bytes"])
        elif name == "photo_publish" and "ms" in nums and fields.get("usb") == "true" and fields.get("saved") == "true":
            saves.append(nums["ms"])
        elif name == "usb_batch_rate" and "bytes" in nums and nums.get("ms", 0) > 0:
            batches.append(nums)

    def total(key):
        return sum(w[key] for w in active) if active and all(key in w for w in active) else None

    def peak(key, fn=max):
        return fn((w[key] for w in active if key in w), default=None)

    def average(key, count):
        value = total(key)
        return ratio(value, total(count)) if value is not None else None

    def worst_window(key):
        return max((w[key] for w in active if w.get(key, -1) >= 0), default=None)

    def window_summary(rows):
        def worst(key):
            return max((w[key] for w in rows if w.get(key, -1) >= 0), default=None)
        return {
            "windows": len(rows),
            "min_fps_1s": min((w["min_fps"] for w in rows if "min_fps" in w), default=None),
            "freeze_ms": worst("freeze_ms"),
            "worst_p95_ms": {name: worst(name + "_p95_ms") for name in
                             ("gap", "wait", "frame_hold", "frame_first", "chunk_wait",
                              "chunk_hold", "chunk_first", "draw")},
        }

    # Do not pool/average percentiles or label mixed five-second windows as isolated captures.
    groups = {}
    for row in active:
        if "chunks" not in row:
            continue
        caption = "with_partial" if row["chunks"] else "no_partial"
        if row.get("capture_rounds") or row.get("blackouts"):
            caption += "_capture"
        groups.setdefault(caption, []).append(row)

    gaps.sort()
    intervals = [w for w in active if w.get("gap_avg_ms", -1) >= 0]
    return {
        "startup_ms": timing,
        "hardware_detach_events": detachments,
        "monitor_link_loss_sessions": lost_sessions,
        "window_groups": {key: window_summary(rows) for key, rows in groups.items()},
        "stages": {k: {"n": len(v), "median_ms": median(v), "max_ms": max(v)}
                   for k, v in stage_ms.items() if v},
        "worst_window_p95_ms": worst_window("gap_p95_ms"),
        "af_worst_window_p95_ms": worst_window("af_p95_ms"),
        "af_intervals": total("af_intervals"), "af_longest_freeze_ms": peak("af_freeze_ms"),
        "catalog_ms": total("catalog_ms"), "catalog_requests": total("catalog_requests"),
        "background_yield_ms": total("yield_ms"),
        "windows": len(active), "excluded_idle_windows": background,
        "fps": ratio(1000 * (total("frames") or 0), total("ms")),
        "min_fps_1s": peak("min_fps", min),
        "approx_frame_interval_ms": ratio(sum(w["gap_avg_ms"] * w["frames"] for w in intervals),
                                          sum(w["frames"] for w in intervals)),
        "longest_freeze_ms": peak("freeze_ms"),
        "draw_fps": ratio(1000 * total("drawn"), total("ms")) if total("drawn") is not None else None,
        "draw_longest_freeze_ms": peak("draw_freeze_ms"),
        "mean_bytes_per_lv_request": average("frame_bytes", "requests"),
        "mean_bytes_per_partial": average("chunk_bytes", "chunks"),
        "frame_hold_mean_ms": average("frame_hold_ms", "requests"),
        **{k: total(k) for k in ("decoded", "drawn", "bulk_reads", "sink_us", "frame_bytes", "chunk_bytes")},
        "lv_lock_mean_ms": average("wait_ms", "requests"), "lv_lock_max_ms": peak("wait_max_ms"),
        "chunk_hold_mean_ms": average("chunk_hold_ms", "chunks"), "chunk_hold_max_ms": peak("chunk_max_ms"),
        "chunk_lock_mean_ms": average("chunk_wait_ms", "chunks"), "other_hold_max_ms": peak("other_max_ms"),
        **{k: total(k) for k in ("body_busy", "tx_err", "capture_rounds", "blackouts", "duplicates")},
        "photo_gap_n": len(gaps), "photo_gap_p50_ms": median(gaps) if gaps else None,
        "photo_gap_p95_ms": gaps[math.ceil(.95 * len(gaps)) - 1] if gaps else None,
        "saved_n": len(saves), "publish_p50_ms": median(saves) if saves else None,
        "prefetched_bytes": sum(staged) if staged else None, "batches": len(batches),
        "batch_MiB_s": ratio(sum(b["bytes"] for b in batches) * 1000,
                             sum(b["ms"] for b in batches) * 1024 ** 2),
    }


def self_test():
    sample = [
        "usb_timing stage=enum_no_grant ms=2 delta_ms=2 attempt=1",
        "usb_timing stage=first_decoded ms=625 delta_ms=22 attempt=1",
        "usb_capture_scan ms=60 handles=3 found=3 fallback=false",
        "usb_publish_stage stage=recipe ms=420",
        "12-13 01:00:00.000 usb_lv_window idle=false ms=5000 frames=150 min_fps=29 gap_avg_ms=33 freeze_ms=51 af_p95_ms=52",
        "usb_lv_window idle=false ms=6000 frames=0 min_fps=0 gap_avg_ms=-1 freeze_ms=6000",
        "usb_lv_window idle=true ms=5000 frames=25 min_fps=5",
        "usb_next_photo bytes=500 slot=1",
        "photo_publish ms=12 bytes=25 usb=true saved=true",
        "photo_publish ms=99 bytes=35 usb=true saved=false",
        "usb_batch_rate ms=500 bytes=1048576 preview=true",
    ] + ["usb_photo_gap ms=%d preview=true" % n for n in range(1, 21)]
    result = summarize(sample)
    assert result["fps"] == 13.636 and result["min_fps_1s"] == 0
    assert result["approx_frame_interval_ms"] == 33 and result["longest_freeze_ms"] == 6000
    assert result["batch_MiB_s"] == 2 and result["publish_p50_ms"] == 12 and result["prefetched_bytes"] == 500
    assert result["photo_gap_p50_ms"] == 10.5 and result["photo_gap_p95_ms"] == 19
    assert result["af_worst_window_p95_ms"] == 52 and result["worst_window_p95_ms"] is None
    assert result["stages"]["scan_direct"]["median_ms"] == 60 and result["stages"]["recipe"]["max_ms"] == 420
    assert result["startup_ms"][1]["stage"] == "first_decoded" and result["startup_ms"][1]["ms"] == 625
    assert result["body_busy"] is None and summarize([])["fps"] is None
    probe = summarize([
        "NLinkUsbPerf: usb_timing stage=enum_no_grant ms=2 enum_id=4 session=7",
        "NLinkUsbPerf: usb_detach enum_id=4 session=8 preview=true",
        "NLinkUsbPerf: usb_lv_window idle=false ms=5000 frames=150 drawn=146 chunks=0 wait_p95_ms=0",
        "NLinkUsbPerf: usb_lv_window idle=false ms=5000 frames=130 drawn=123 chunks=80 wait_p95_ms=5 "
        "chunk_hold_p95_ms=7 draw_p95_ms=53 min_fps=7",
    ])
    assert probe["draw_fps"] == 26.9 and probe["hardware_detach_events"][0]["enum"] == 4
    assert probe["window_groups"]["with_partial"]["worst_p95_ms"]["chunk_hold"] == 7
    assert probe["window_groups"]["no_partial"]["worst_p95_ms"]["wait"] == 0
    assert result["draw_fps"] is None and result["window_groups"] == {}
    print("Synthetic log checks passed; no camera measurements.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="*", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
    elif not args.logs:
        parser.error("pass --self-test or one or more exported text logs")
    for path in args.logs:
        with path.open(encoding="utf-8-sig", errors="replace") as handle:
            print(json.dumps({path.name: summarize(handle)}, indent=2, ensure_ascii=False))
