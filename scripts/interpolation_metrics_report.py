"""Compare the interpolation backends (SVP 4, fruc_vulkan) on the metrics NuvioDV collects (#15).

Usage: python interpolation_metrics_report.py [streams.jsonl ...]
Default input: %APPDATA%/NuvioDV/interpolation-metrics/streams.jsonl and streams.1.jsonl.
Streams are grouped by source class (size, frame rate, dynamic range) and backend. Picture quality
is not measured here; the report covers performance and reliability.
"""
import json
import os
import sys
from collections import defaultdict


def default_inputs():
    base = os.path.join(os.environ.get("APPDATA", ""), "NuvioDV", "interpolation-metrics")
    return [os.path.join(base, name) for name in ("streams.1.jsonl", "streams.jsonl")]


def size_class(source):
    width, height = source.get("width", 0), source.get("height", 0)
    if width > 2560 or height > 1440:
        return "2160p"
    if width > 1920 or height > 1080:
        return "1440p"
    if width > 1280 or height > 720:
        return "1080p"
    return "720p-"


def fps_class(fps):
    if not fps:
        return "?fps"
    for name, low, high in (("24", 23.0, 24.5), ("25", 24.5, 26.0), ("30", 29.0, 31.0), ("50", 49.0, 51.0), ("60", 59.0, 61.0)):
        if low <= fps < high:
            return name + "fps"
    return "%.0ffps" % fps


def range_class(source):
    transfer = (source.get("transfer") or "").lower()
    if transfer.startswith("dolby"):
        return "DV%s" % (source.get("dolbyVisionProfile") or "")
    if transfer in ("hdr10", "hlg"):
        return transfer.upper()
    return "SDR"


def read(paths):
    records = []
    for path in paths:
        if not os.path.isfile(path):
            continue
        with open(path, encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if not line:
                    continue
                try:
                    records.append(json.loads(line))
                except ValueError:
                    pass  # an interrupted line
    return records


def mean(values):
    values = [v for v in values if v is not None]
    return sum(values) / len(values) if values else None


def fmt(value, pattern="%.1f"):
    return "-" if value is None else pattern % value


def main(argv):
    paths = argv[1:] or default_inputs()
    records = read(paths)
    if not records:
        print("No interpolation metrics found in: " + ", ".join(paths))
        return 0
    groups = defaultdict(list)
    for record in records:
        source = record.get("source") or {}
        key = (size_class(source), fps_class(source.get("fps")), range_class(source)) if source else ("unknown", "", "")
        groups[key].append(record)

    header = ("class", "backend", "streams", "interp min", "out fps", "of target", "drops/min",
              "breaches/h", "failed", "fallback", "to target ms", "seek ms", "cpu %")
    rows = []
    for key in sorted(groups):
        by_backend = defaultdict(list)
        for record in groups[key]:
            by_backend[record.get("backend", "?")].append(record)
        for backend in sorted(by_backend):
            items = by_backend[backend]
            outcomes = [r.get("outcome", {}) for r in items]
            costs = [r.get("cost", {}) for r in items]
            minutes = sum(o.get("interpolatingSeconds", 0) for o in outcomes) / 60.0
            drops = sum(o.get("presentationDrops", 0) + o.get("decoderDrops", 0) for o in outcomes)
            breaches = sum(o.get("budgetBreaches", 0) for o in outcomes)
            ratios = []
            for record, outcome in zip(items, outcomes):
                # Output and target are means over the same active samples (schema 2); older records had no matching target.
                target = outcome.get("meanTargetFps")
                achieved = outcome.get("meanOutputFps")
                if target and achieved:
                    ratios.append(achieved / target)
            cpu = mean([c.get("meanProcessCpu") for c in costs])
            ratio = mean(ratios)
            rows.append((
                " ".join(k for k in key if k), backend, str(len(items)), fmt(minutes),
                fmt(mean([o.get("meanOutputFps") for o in outcomes])),
                fmt(ratio * 100 if ratio is not None else None, "%.0f%%"),
                fmt(drops / minutes if minutes > 0 else None, "%.2f"),
                fmt(breaches / (minutes / 60.0) if minutes > 0 else None, "%.1f"),
                str(sum(1 for o in outcomes if o.get("failures"))),
                str(sum(1 for o in outcomes if o.get("fallbackToPlain"))),
                fmt(mean([c.get("timeToTargetRateMs") for c in costs]), "%.0f"),
                fmt(mean([c.get("meanSeekRecoveryMs") for c in costs]), "%.0f"),
                fmt(cpu * 100 if cpu is not None else None, "%.0f"),
            ))
    widths = [max(len(h), *(len(r[i]) for r in rows)) for i, h in enumerate(header)]
    print("  ".join(h.ljust(widths[i]) for i, h in enumerate(header)))
    for row in rows:
        print("  ".join(cell.ljust(widths[i]) for i, cell in enumerate(row)))
    print("\n%d streams from %s. Picture quality is not measured; judge it by eye." % (len(records), ", ".join(p for p in paths if os.path.isfile(p))))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
