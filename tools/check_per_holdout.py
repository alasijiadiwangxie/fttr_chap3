"""Recheck frozen AWGN crossings and RBIR at additional interference depths."""
import argparse
import csv
import math
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from statistics import mean

import numpy as np

from run_link_checks import ROOT, Sample, decode, samples

DEPTHS = (0, 2, 4, 8, 10, 12)
LENGTH = 1458
TARGET = 0.10
PHY = ROOT / "src/main/resources/phy"


def csv_rows(path):
    with path.open(encoding="ascii", newline="") as stream:
        return list(csv.DictReader(stream))


def save(path, rows):
    with path.open("w", encoding="ascii", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=rows[0], lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def interval(errors, n):
    """Two-sided pointwise Wilson score interval for the decoder error rate."""
    z = 1.959963984540054
    p = errors / n
    center = (p + z*z / (2*n)) / (1 + z*z/n)
    half = z * math.sqrt((p * (1-p) + z*z / (4*n)) / n) / (1 + z*z/n)
    return max(0, center - half), min(1, center + half)


class Reference:
    def __init__(self, work):
        curves = np.loadtxt(PHY / "awgn.csv", delimiter=",", skiprows=1)
        self.awgn = [curves[curves[:, 0] == m, 1:].T for m in range(12)]
        self.mi = np.loadtxt(PHY / "rbir.csv", delimiter=",", skiprows=1).T
        self.slots = {}
        for line in (work / "slots.txt").read_text(encoding="ascii").splitlines():
            mode, index, *segments = line.split()
            if len(segments) != 234 or set(segments) - set("0123"):
                raise ValueError("invalid tone plan")
            self.slots[mode, int(index)] = [segments.count(str(i)) for i in range(4)]

    def crossing(self, mcs):
        db, success, bits = self.awgn[mcs]
        required = (1 - TARGET) ** (bits[0] / (8 * LENGTH))
        return float(np.interp(required, success, db))

    def per(self, job, bits):
        counts = self.slots[job.mode, job.slot]
        hit = sum(count for i, count in enumerate(counts) if job.mask & (1 << i))
        top, bottom = job.snr_db, job.snr_db - job.drop_db
        db = top if hit == 0 else bottom
        if 0 < hit < 234 and top != bottom:
            grid = self.mi[0]
            info = self.mi[(1, 2, 2, 3, 3, 4, 4, 4, 5, 5, 6, 6)[job.mcs]]
            low, high = np.interp([bottom, top], grid, info)
            avg = (low * hit + high * (234 - hit)) / 234
            db = min(top, max(bottom, np.interp(avg, info, grid)))
        snr, success, reference = self.awgn[job.mcs]
        return float(db), float(1 - np.interp(db, snr, success) ** (bits / reference[0]))


def experiment(ref):
    for mcs in range(12):
        for i, offset in enumerate((-0.25, 0, 0.25)):
            yield Sample("crossing", mcs, ref.crossing(mcs) + offset, 0, 0, 0, "RRU",
                         LENGTH, 1000, 900000 + mcs * 10 + i)
    # Repeat the complete prior mask design. Match seeds across depths and modes.
    for job in samples(False):
        if job.split == "partial":
            for depth in DEPTHS:
                yield job._replace(drop_db=depth, seed=job.seed + 600000)


def check_reference(ref, archive, jobs):
    # Prior Java predictions are used only for testing the independent lookup code.
    original = list(samples(False))
    results = csv_rows(archive / "link_samples.csv")
    if len(results) != len(original):
        raise ValueError("unexpected calibration archive")
    seen = set()
    for row in csv_rows(archive / "link_predictions.csv"):
        if row["method"] == "RBIR":
            i = int(row["sample"]) - 1
            db, per = ref.per(original[i], int(results[i]["information_bits"]))
            if abs(db - float(row["effective_db"])) > 1e-7 or abs(per - float(row["predicted_per"])) > 1e-7:
                raise ValueError(f"Java/Python RBIR disagreement at sample {i+1}")
            seen.add(i)
    if len(seen) != 804:
        raise ValueError("missing reference cases")
    previous = {int(r["seed"]) for r in results + csv_rows(archive / "fading_validation.csv")}
    if previous.intersection(job.seed for job in jobs):
        raise ValueError("decoder seed reused")


def evaluate(ref, job, decoded):
    errors, bits = decoded
    db, predicted = ref.per(job, bits)
    _, nominal = ref.per(job, job.payload_bytes * 8)
    lower, upper = interval(errors, job.trials)
    ratio = job.payload_bytes * 8 / bits
    per = errors / job.trials
    return dict(job._asdict(), errors=errors, information_bits=bits, effective_db=db,
                full_per=per, full_lower95=lower, full_upper95=upper, predicted_full=predicted,
                scaled_per=1-(1-per)**ratio, scaled_lower95=1-(1-lower)**ratio,
                scaled_upper95=1-(1-upper)**ratio, predicted_nominal=nominal)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--archive", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--workers", type=int, default=8)
    args = parser.parse_args()
    if args.workers < 1:
        parser.error("--workers must be positive")
    ref = Reference(args.work)
    jobs = list(experiment(ref))
    check_reference(ref, args.archive, jobs)
    command = [args.work / name for name in ("link_reference.exe", "matrices.txt", "slots.txt")]
    batches = 4 * args.workers + 1
    results = {}
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        tasks = [pool.submit(decode, command, {i: jobs[i] for i in range(s, len(jobs), batches)})
                 for s in range(batches)]
        for task in as_completed(tasks):
            results.update(task.result())
            print(f"Decoded {len(results)}/{len(jobs)} cases", flush=True)
    rows = [evaluate(ref, job, results[i]) for i, job in enumerate(jobs)]
    crossings = [r for r in rows if r["split"] == "crossing"]
    masks = [r for r in rows if r["split"] == "partial"]
    summary = []
    for depth in DEPTHS:
        for mode in ("all", "RRU", "DRU"):
            group = [r for r in masks if r["drop_db"] == depth and mode in ("all", r["mode"])]
            errors = [r["predicted_full"] - r["full_per"] for r in group]
            if len(group) != (768 if mode == "all" else 384):
                raise ValueError("unbalanced grid")
            summary.append(dict(drop_db=depth, mode=mode, cases=len(group),
                                trials=sum(r["trials"] for r in group), full_per=mean(r["full_per"] for r in group),
                                mae_pp=100*mean(map(abs, errors)), bias_pp=100*mean(errors),
                                max_abs_pp=100*max(map(abs, errors))))
    args.out.mkdir(parents=True, exist_ok=True)
    save(args.out / "holdout_crossings.csv", crossings)
    save(args.out / "holdout_masks.csv", masks)
    save(args.out / "holdout_summary.csv", summary)


if __name__ == "__main__":
    main()
