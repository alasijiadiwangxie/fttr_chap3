"""Generate WLAN codeword-level calibration data and independent validation samples."""
import argparse
import csv
import subprocess
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import NamedTuple


ROOT = Path(__file__).resolve().parents[1]
# Approximate 50% error crossings of ns-3.47 AwgnErrorTableLdpc1458 in dB.
# These only locate the SNR sweeps. Success probabilities come from the decoder.
CENTERS = (-0.94, 2.07, 4.57, 7.55, 10.61, 14.78, 16.15, 17.65, 21.29, 23.09, 26.38, 28.43)
INFO_BITS = (972, 972, 1458, 972, 1458, 1296, 1458, 1620, 1458, 1620, 1458, 1620)


class Sample(NamedTuple):
    split: str
    mcs: int
    snr_db: float | str
    drop_db: int
    mask: int
    slot: int
    mode: str
    payload_bytes: int
    trials: int
    seed: int


def samples(smoke):
    for mcs, center in enumerate(CENTERS):
        if smoke and mcs not in (0, 9, 11):
            continue
        grid = round(center * 4) / 4
        for i in range(-6, 11):
            yield Sample("train", mcs, grid + i / 4, 0, 0, 0, "RRU", 1458,
                         2 if smoke else 200, 100000 + 100 * mcs + i + 6)
        for mode in ("RRU", "DRU"):
            yield Sample("clean", mcs, "clean", 0, 0, 0, mode, 1458, 2, 200000 + mcs)
        for i, offset in enumerate((-0.375, 0.125, 0.625)):
            yield Sample("awgn", mcs, grid + offset, 0, 0, 0, "RRU", 1458,
                         2 if smoke else 100, 300000 + 10 * mcs + i)
        for mask in range(16):
            slot = (3 * mask + mcs) % 4
            length = (256, 1200, 1500, 1458)[slot]
            for i, offset in enumerate((1.5, 4.5)):
                for mode in ("RRU", "DRU"):
                    yield Sample("partial", mcs, round(center + offset, 2), 6, mask, slot, mode,
                                 length, 2 if smoke else 100, 400000 + 100 * mcs + 2 * mask + i)


def decode(command, batch):
    """Validate every returned job ID, decoder count and payload extent."""
    stdin = "".join(" ".join(map(str, (idx, *sample[1:]))) + "\n" for idx, sample in batch.items())
    proc = subprocess.run(command, input=stdin, capture_output=True, text=True)
    if proc.returncode:
        raise RuntimeError(f"Decoder exited with {proc.returncode}: {proc.stderr.strip()}")
    results = {}
    for line in proc.stdout.splitlines():
        idx, trials, errors, k, words = map(int, line.split())
        if idx not in batch or idx in results:
            raise ValueError(f"Unexpected or duplicate decoder response {idx}")
        sample = batch[idx]
        if (trials != sample.trials or not 0 <= errors <= trials or k != INFO_BITS[sample.mcs]
                or words != (8 * sample.payload_bytes + k - 1) // k):
            raise ValueError(f"Inconsistent decoder response {line!r} for {sample}")
        if sample.split == "clean" and errors:
            raise ValueError(f"Noiseless decoding failure for {sample}")
        results[idx] = (errors, k * words)
    if batch.keys() != results.keys():
        raise ValueError(f"Missing decoder samples {batch.keys() - results.keys()}")
    return results


def pava(points):
    """Pool adjacent drops in success probability, weighting by trial count."""
    blocks = []
    for successes, trials in points:
        blocks.append((1, successes, trials))
        while len(blocks) > 1:
            n, a, b = blocks[-2]
            m, c, d = blocks[-1]
            if a * d <= c * b:
                break
            blocks[-2:] = [(n + m, a + c, b + d)]
    return [ok / total for count, ok, total in blocks for _ in range(count)]


def export(out, table, jobs, results):
    out.mkdir(parents=True, exist_ok=True)
    table.parent.mkdir(parents=True, exist_ok=True)
    with (out / "link_samples.csv").open("w", encoding="ascii", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow((*Sample._fields[:-1], "errors", "information_bits", "seed"))
        for idx, job in enumerate(jobs):
            writer.writerow((*job[:-1], *results[idx], job.seed))
    with table.open("w", encoding="ascii", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(("mcs", "snr_db", "success", "information_bits"))
        for mcs in sorted({j.mcs for j in jobs}):
            training = [(j, *results[i]) for i, j in enumerate(jobs)
                        if j.split == "train" and j.mcs == mcs]
            estimates = pava((j.trials - errors, j.trials) for j, errors, _ in training)
            for (job, _, bits), success in zip(training, estimates, strict=True):
                writer.writerow((mcs, job.snr_db, success, bits))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--smoke", action="store_true", help="Small run under .codex-tmp only")
    args = parser.parse_args()
    if args.workers < 1:
        parser.error("--workers must be positive")
    out = args.out.resolve()
    if args.smoke and (ROOT / ".codex-tmp").resolve() not in out.parents:
        parser.error("--smoke requires a temporary --out under .codex-tmp")
    table = out / "awgn.csv" if args.smoke else ROOT / "src/main/resources/phy/awgn.csv"
    work = args.work.resolve()
    command = [work / name for name in ("link_reference.exe", "matrices.txt", "slots.txt")]
    for path in command:
        if not path.is_file():
            parser.error(f"Missing decoder input {path}")
    jobs = list(samples(args.smoke))
    batches = min(len(jobs), args.workers * 4)
    results = {}
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        tasks = [pool.submit(decode, command, {i: jobs[i] for i in range(start, len(jobs), batches)})
                 for start in range(batches)]
        for task in as_completed(tasks):
            results.update(task.result())
            print(f"Decoded {len(results)}/{len(jobs)} samples", flush=True)
    export(out, table, jobs, results)
    print(f"{sum(j.trials for j in jobs)} packets. Raw data in {out}, AWGN table at {table}")


if __name__ == "__main__":
    main()
