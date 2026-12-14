"""Build the MCS 8, two-stream channel table and select a point using link data only.

Run from the project with python -B tools/channel15_calibrate.py --workers 9.
The standalone source matrices and tone plans are retained beside the CSV files.
"""
import argparse
import csv
import hashlib
import itertools
import json
import math
import platform
import statistics
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from fractions import Fraction
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "results" / "261214-信道参数敏感性" / "csv"
WORK = ROOT / ".codex-tmp" / "ch15-cal-261214"
CPP = ROOT / "tools" / "link_reference.cpp"
EXE = WORK / "link_reference.exe"
MATRIX = OUT / "channel15_matrices.txt"
SLOTS = OUT / "channel15_slots242.txt"
FLAGS = ["-O3", "-std=c++17", "-march=native", "-ffp-contract=off", "-fno-trapping-math"]
TONES = {52: 48, 106: 102, 242: 234, 484: 468}
DISTANCES = {52: 3, 106: 6, 242: 9, 484: 12}
LENGTHS = (500, 1000, 1200, 1500)
WORDS = (3, 6, 7, 9)
POINTS = tuple(itertools.product((22, 25, 28), (0, 1, 3, 6, 9)))
MODES = ("RRU", "DRU")
HEADER = ("snr_db", "drop_db", "ru", "bytes", "mode", "slot", "mask", "success",
          "hit_fraction", "errors", "trials", "seed", "words", "profile_id")
SPLITS = {"calibration": 2000, "holdout": 1000}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def source_inputs():
    # The saved copies support replay without the previous experiment's temporary directory.
    for path, source, sha in [
        (MATRIX, "matrices.txt", "66aabcd28f0045153527e2f749744eb1a9d2dc8b1a75fd62664410c02e312201"),
        (SLOTS, "slots.txt", "3699a2a378001496710e148d71f72200afc9d4302148bc781a9c1683ca5bd87f")
    ]:
        old = ROOT / ".codex-tmp" / "local-shdars" / "ldpc" / source
        if not path.exists() and old.exists() and digest(old) == sha:
            path.write_bytes(old.read_bytes())
        if digest(path) != sha:
            raise ValueError(f"Reference file hash mismatch: {path}")
    rows = [list(map(int, line.split())) for line in MATRIX.read_text().splitlines()]
    if len(rows) != 30 or any(len(row) != 24 for row in rows):
        raise ValueError("Malformed F-3 matrix dimensions")
    for start, end, edges in ((0, 12, 86), (12, 20, 88), (20, 26, 85), (26, 30, 79)):
        cells = list(itertools.chain.from_iterable(rows[start:end]))
        if sum(v >= 0 for v in cells) != edges or not all(-1 <= v < 81 for v in cells):
            raise ValueError("Malformed F-3 matrix entries")
    exact = {}
    for line in SLOTS.read_text().splitlines():
        mode, slot, *segs = line.split()
        values = tuple(map(int, segs))
        if len(values) != 234 or any(k not in range(4) for k in values):
            raise ValueError("Bad reference segment")
        exact[mode, int(slot)] = values
    if set(exact) != set(itertools.product(MODES, range(4))):
        raise ValueError("Missing RU242 plan")
    return exact


def segments(ru, mode, slot):
    n = TONES[ru]
    if mode == "RRU":
        if ru == 484:
            return (2 * slot,) * 234 + (2 * slot + 1,) * 234
        return (slot // (4 if ru == 52 else 2 if ru == 106 else 1),) * n
    extra = ((slot + 3) % 4, slot % 4) if n % 4 else ()
    return tuple(j for j in range(4) for _ in range(n // 4 + (j in extra)))


def profiles(exact=None):
    # Keys include RU size. The full data-tone sequence, not just the hit
    # count, determines equivalence. Slots and masks with equal keys share trials.
    rows = {}
    for snr, drop in POINTS:
        for ru in ([242] if exact else TONES):
            for mode, slot in itertools.product(MODES, range(4 * 242 // ru if ru >= 242 else 16 if ru == 52 else 8)):
                plan = exact[mode, slot] if exact else segments(ru, mode, slot)
                if len(plan) != TONES[ru]:
                    raise ValueError("Wrong tone count")
                for mask in range(16):
                    hit = tuple((mask >> j) & 1 for j in plan)
                    key = ru, bytes(snr - drop * h for h in hit)
                    rows[snr, drop, ru, mode, slot, mask] = key, sum(hit) / len(hit)
    return rows


def profile_id(key):
    return hashlib.sha256(key[0].to_bytes(2, "little") + key[1]).hexdigest()[:24]


def seed_for(split, key):
    return int(hashlib.sha256((split + ":" + profile_id(key)).encode()).hexdigest()[:16], 16)


def run_batch(keys, split, verify=False):
    trials = 32 if verify else SPLITS[split]
    stdin = "".join(f"{profile_id(key)} {key[0]} {trials} {seed_for(split, key)} "
                    + " ".join(map(str, key[1])) + "\n" for key in keys)
    cmd = [EXE, MATRIX, "--channel15"] + (["--verify"] if verify else [])
    proc = subprocess.run(cmd, input=stdin, text=True, capture_output=True)
    if proc.returncode:
        raise RuntimeError(proc.stderr)
    results = {}
    for line, key in zip(proc.stdout.splitlines(), keys, strict=True):
        identifier, n, *err = line.split()
        counts = tuple(map(int, err))
        if (identifier != profile_id(key) or int(n) != trials or len(counts) != 4
                or not 0 <= counts[0] <= counts[1] <= counts[2] <= counts[3] <= trials):
            raise ValueError("Bad decoder output: " + line)
        results[key] = counts
    return results


def measure(keys, split, workers):
    # Checkpoint in the task-owned directory so an interrupted run can resume.
    stamp = digest(CPP)[:16] + digest(Path(__file__))[:16]
    cache = WORK / f"{stamp}-{split}.csv"
    saved = {}
    if cache.exists():
        for name, *counts in csv.reader(cache.read_text().splitlines()):
            saved[name] = tuple(map(int, counts))
    results = {key: saved[profile_id(key)] for key in keys if profile_id(key) in saved}
    todo = [key for key in keys if key not in results]
    start = time.monotonic()
    print(f"{split}: {len(keys)} unique profiles, {len(todo)} to run", flush=True)
    with ThreadPoolExecutor(max_workers=workers) as pool, cache.open("a", newline="") as out:
        jobs = [pool.submit(run_batch, todo[i:i+5], split) for i in range(0, len(todo), 5)]
        writer = csv.writer(out)
        for j, future in enumerate(as_completed(jobs)):
            batch = future.result()
            results.update(batch)
            writer.writerows((profile_id(key), *counts) for key, counts in batch.items())
            out.flush()
            if j % 20 == 0 or j + 1 == len(jobs):
                print(f"{split}: {len(results)}/{len(keys)}, {time.monotonic()-start:.1f} s", flush=True)
    return results


def export(path, rows, results, split):
    trials = SPLITS[split]
    with path.open("w", newline="", encoding="ascii") as stream:
        out = csv.writer(stream, lineterminator="\n")
        out.writerow(HEADER)
        for (snr, drop, ru, mode, slot, mask), (key, fraction) in rows.items():
            for length, count, words in zip(LENGTHS, results[key], WORDS, strict=True):
                out.writerow((snr, drop, ru, length, mode, slot, mask, (trials-count)/trials,
                              fraction, count, trials, seed_for(split, key), words, profile_id(key)))
    print(f"Wrote {len(rows)*4} rows to {path.name}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=9)
    args = parser.parse_args()
    if not 1 <= args.workers <= 9:
        parser.error("workers must be in [1,9]")
    OUT.mkdir(parents=True, exist_ok=True)
    WORK.mkdir(parents=True, exist_ok=True)
    exact = source_inputs()
    regular = profiles()
    check = profiles(exact)
    keys = sorted(set(key for key, _ in regular.values()))
    all_keys = sorted(set(keys) | {key for key, _ in check.values()})
    if len({seed_for(s, k) for s in SPLITS for k in all_keys}) != 2 * len(all_keys):
        raise ValueError("Overlapping random seeds")
    subprocess.run(["g++", *FLAGS, CPP, "-o", EXE], check=True)
    test = [k for k in keys if min(k[1]) == 19 and max(k[1]) == 22]
    run_batch(test, "selftest", verify=True)
    calibration = measure(keys, "calibration", args.workers)
    export(OUT / "channel15_phy.csv", regular, calibration, "calibration")
    holdout = measure(all_keys, "holdout", args.workers)
    export(OUT / "channel15_phy_holdout.csv", regular, holdout, "holdout")
    export(OUT / "channel15_phy_exact242.csv", check, holdout, "holdout")


if __name__ == "__main__":
    main()
