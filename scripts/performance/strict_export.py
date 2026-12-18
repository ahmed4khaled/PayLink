"""Export token-free samples and derive wall-clock rates from the immutable observations."""
import argparse
import collections
import gzip
import json
from pathlib import Path


def inside(t, start, end):
    return t is not None and start <= t < end


def window(rows, start, duration):
    def during(t):
        return inside(t, start, start + duration)
    offered = [r for r in rows if during(r[3])]
    def accepted(r):
        return r[6] in (200, 201, 202) and r[7] != "REJECTED"
    counts = {
        "starts": sum(during(r[4]) for r in rows),
        "accepted_http": sum(accepted(r) and during(r[5]) for r in rows),
        "funds_held": sum(during(r[13]) for r in rows),
        "completed": sum(during(r[10]) for r in rows),
        "cohort_completed": sum(during(r[10]) for r in offered),
        "cohort_accepted_http": sum(accepted(r) and during(r[5]) for r in offered),
        "cohort_admitted": sum(during(r[13]) for r in offered),
    }
    return dict(seconds=duration, counts=counts, rates={k: round(v / duration, 6) for k, v in counts.items()},
                responses=collections.Counter(r[6] for r in offered),
                http_error_pct=round(100 * sum(r[6] not in (200, 201, 202) for r in offered) / len(offered), 6)
                if offered else None,
                rejected_pct=round(100 * sum(r[8] == "REJECTED" for r in offered) / len(offered), 6)
                if offered else None, outcomes=collections.Counter(r[8] for r in offered),
                backlogged_at_end=sum(r[13] is not None and r[13] < start + duration
                                      and (r[10] is None or r[10] >= start + duration) for r in rows))


def export(source, dest):
    dest.mkdir(parents=True, exist_ok=True)
    meta = json.loads((source / "meta.json").read_text())
    rows = json.loads((source / "anonymous.json").read_text())
    if any(len(r) != 14 or r[2] not in range(3) for r in rows):
        raise ValueError("Unexpected format")
    elapsed = 0
    phases = {}
    for label, seconds, rate, _ in meta["phases"]:
        entry = window(rows, elapsed, seconds)
        entry.update(offered_rate=rate, planned=seconds * rate, dropped=seconds * rate - sum(entry["responses"].values()))
        phases[label] = entry
        elapsed += seconds
    if meta["phases"][0][0] == "fill":
        fill = meta["phases"][0][1]
        phases["all_measured"] = window(rows, fill, elapsed - fill)
    (dest / "rates.json").write_text(json.dumps(phases, indent=2) + "\n")
    for name in ("summary.json", "sql.json", "plans.txt", "jfr.txt", "api.txt", "db.txt", "meta.json", "anonymous.json"):
        file = source / name
        if file.exists():
            blob = file.read_bytes()
            if name in ("anonymous.json", "meta.json"):
                (dest / (name + ".gz")).write_bytes(gzip.compress(blob, mtime=0))
            else:
                (dest / name).write_bytes(blob)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    export(args.source, args.destination)
