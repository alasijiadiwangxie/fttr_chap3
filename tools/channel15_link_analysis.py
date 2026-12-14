"""独立核验链路表并仅用留出误包率选点。运行 python -B tools/channel15_link_analysis.py。"""
import csv
import hashlib
import json
import math
from bisect import bisect_right
from collections import Counter
from itertools import product
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "results" / "261214-信道参数敏感性" / "csv"
PHY = ROOT / "src/main/resources/phy"
POINTS = tuple(product((22, 25, 28), (0, 1, 3, 6, 9)))
MODES = ("RRU", "DRU")
SLOTS = {52: 16, 106: 8, 242: 4, 484: 2}
TONES = {52: 48, 106: 102, 242: 234, 484: 468}
LENGTHS = (500, 1000, 1200, 1500)
K = 1458  # 每个完整码字的信息位数
TRIALS = {"calibration": 2000, "holdout": 1000}
HEADER = ("snr_db,drop_db,ru,bytes,mode,slot,mask,success,hit_fraction,"
          "errors,trials,seed,words,profile_id").split(",")
# 全局八段中选四段。固定低四位后，高四位恰好补足四段的组合数。
MASKS = tuple(math.comb(4, 4 - mask.bit_count()) for mask in range(16))
WEIGHT = 16 * math.comb(8, 4)  # 各尺寸槽加权到 16 个，只作积分权重


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def exact_plans(path):
    if digest(path) != "3699a2a378001496710e148d71f72200afc9d4302148bc781a9c1683ca5bd87f":
        raise ValueError("RU242 tone plan hash mismatch")
    plans = {}
    for line in path.read_text(encoding="ascii").splitlines():
        mode, slot, *seq = line.split()
        key = mode, int(slot)
        if key in plans or len(seq) != 234 or set(seq) - set("0123"):
            raise ValueError(f"Bad RU242 plan: {key}")
        plans[key] = tuple(map(int, seq))
    if set(plans) != set(product(MODES, range(4))):
        raise ValueError("Incomplete RU242 plans")
    return plans


def plan(ru, mode, slot):
    n = TONES[ru]
    if mode == "RRU":
        return tuple((slot * n + i) * 4 // (SLOTS[ru] * n) for i in range(n))
    counts = [n // 4] * 4
    for i in range(n % 4):
        counts[(slot - i) % 4] += 1
    return tuple(j for j, count in enumerate(counts) for _ in range(count))


def grid(profiles, exact=None):
    """独立重建物理输入。信噪比相同的子载波数量相同，顺序不同也不能合并。"""
    cells = {}
    for (snr, drop), ru, mode in product(POINTS, [242] if exact else SLOTS, MODES):
        for slot in range(SLOTS[ru]):
            seq = exact[mode, slot] if exact else plan(ru, mode, slot)
            for mask in range(16):
                hit = bytes((mask >> j) & 1 for j in seq)
                spectrum = bytes(snr - drop * flag for flag in hit)
                uid = hashlib.sha256(ru.to_bytes(2, "little") + spectrum).hexdigest()[:24]
                if profiles.setdefault(uid, (ru, spectrum)) != (ru, spectrum):
                    raise ValueError("Physical profile hash collision")
                cells[snr, drop, ru, mode, slot, mask] = uid, sum(hit) / len(hit)
    return cells


def read_table(path, cells, split, errors, seeds):
    trials = TRIALS[split]
    seen = set()
    with path.open(encoding="ascii", newline="") as stream:
        rows = csv.reader(stream)
        if next(rows, None) != HEADER:
            raise ValueError(f"Bad header: {path}")
        for line, row in enumerate(rows, 2):
            a, b, r, size, mode, slot, mask, success, hit, e, n, seed, words, uid = row
            cell = int(a), int(b), int(r), mode, int(slot), int(mask)
            size, e, seed = int(size), int(e), int(seed)
            key = cell, size
            where = f"{path.name}:{line}"
            if cell not in cells or size not in LENGTHS or key in seen:
                raise ValueError(f"{where}: unexpected or duplicate cell {key}")
            seen.add(key)
            if cells[cell] != (uid, float(hit)) or int(words) != math.ceil(8 * size / K):
                raise ValueError(f"{where}: profile, hit fraction or codeword mismatch")
            if int(n) != trials or not 0 <= e <= trials or float(success) != (trials - e) / trials:
                raise ValueError(f"{where}: inconsistent success, errors or trials")
            expected = int(hashlib.sha256(f"{split}:{uid}".encode()).hexdigest()[:16], 16)
            if seed != expected or seeds.setdefault(seed, (split, uid)) != (split, uid):
                raise ValueError(f"{where}: wrong or reused independent seed")
            if errors.setdefault((uid, size), e) != e:
                raise ValueError(f"{where}: conflicting samples for shared profile")
    if len(seen) != len(cells) * len(LENGTHS):
        raise ValueError(f"{path}: incomplete table ({len(seen)} rows)")
    for uid in {v[0] for v in cells.values()}:
        counts = [errors[uid, size] for size in LENGTHS]
        if counts != sorted(counts):
            raise ValueError(f"{path}: inconsistent packet prefixes {uid}")
    return len(seen)


def wilson(errors, n):
    z = 1.959963984540054
    p = errors / n
    center = (p + z*z / (2*n)) / (1 + z*z/n)
    half = z * math.sqrt((p*(1-p) + z*z / (4*n)) / n) / (1 + z*z/n)
    return (0 if errors == 0 else center - half, 1 if errors == n else center + half)


def interp(x, xs, ys):
    i = bisect_right(xs, x)
    if i == 0:
        return ys[0]
    if i == len(xs):
        return ys[-1]
    return ys[i-1] + (ys[i] - ys[i-1]) * ((x - xs[i-1]) / (xs[i] - xs[i-1]))


def rbir_curves(mi_path, awgn_path):
    with mi_path.open(encoding="ascii") as stream:
        db, mi = zip(*[(float(r["snr_db"]), float(r["qam256"])) for r in csv.DictReader(stream)])
    with awgn_path.open(encoding="ascii") as stream:
        grid_db, success, bits = zip(*[(float(r["snr_db"]), float(r["success"]), int(r["information_bits"]))
                                       for r in csv.DictReader(stream) if int(r["mcs"]) == 8])
    if (set(bits) != {11664} or sorted(set(db)) != list(db) or sorted(set(grid_db)) != list(grid_db)
            or not all(0 <= v <= 8 for v in mi) or sorted(mi) != list(mi)
            or not all(0 <= v <= 1 for v in success)
            or sorted(success) != list(success)):
        raise ValueError("Invalid MCS 8 reference curves")

    def predict(spectrum):
        low, high = min(spectrum), max(spectrum)
        effective = low
        if low < high:
            info = math.fsum(n * interp(s, db, mi) for s, n in Counter(spectrum).items()) / len(spectrum)
            effective = max(low, min(high, interp(info, mi, db)))
        return effective, interp(effective, grid_db, success), bits[0]

    return predict


def compare(profiles, calibration, holdout, predict):
    rows = {}
    for uid, (ru, spectrum) in sorted(profiles.items()):
        db, success, bits = predict(spectrum)
        for size in LENGTHS:
            key = uid, size
            full_bits = K * math.ceil(8 * size / K)
            row = dict(profile_id=uid, ru=ru, bytes=size, full_bits=full_bits, effective_db=db,
                       rbir_nominal_per=1-success**(8*size/bits), rbir_full_per=1-success**(full_bits/bits))
            for split, samples in (("calibration", calibration), ("holdout", holdout)):
                n = TRIALS[split]
                e = samples.get(key)
                lo, hi = wilson(e, n) if e is not None else (None, None)
                row.update({split + "_errors": e, split + "_trials": n if e is not None else None,
                            split + "_per": e/n if e is not None else None,
                            split + "_lower95": lo, split + "_upper95": hi})
            rows[key] = row
    return rows


def summarize(samples, target, methods):
    """先取每个格子的绝对误差，再加权。不能先求平均后取绝对值。"""
    total = sum(w for w, _ in samples)
    out = {target: math.fsum(w*r[target] for w, r in samples) / total}
    for name in methods:
        column = name + "_per"
        out[column] = math.fsum(w*r[column] for w, r in samples) / total
        out[name + "_bias_pp"] = 100 * (out[column] - out[target])
        out[name + "_mae_pp"] = 100 * math.fsum(w*abs(r[column]-r[target]) for w, r in samples) / total
        out[name + "_max_abs_pp"] = 100 * max(abs(r[column]-r[target]) for _, r in samples)
    return out


def compare_exact(pairs):
    different = [(w, row) for w, row in pairs if not row["shared"]]
    shared = sum(w for w, r in pairs if r["shared"]) / sum(w for w, _ in pairs)
    subset = summarize(different, "exact_per", ("approx",)) if different else {}
    return dict(shared_weight=shared, different_cells=len(different),
                different_mae_pp=subset.get("approx_mae_pp"),
                different_max_abs_pp=subset.get("approx_max_abs_pp"),
                **summarize(pairs, "exact_per", ("approx",)))


def aggregate(cells, exact, profiles):
    points, breakdown, checks, numerators = [], [], [], {}
    methods = ("calibration", "rbir_nominal", "rbir_full")
    all_pairs = []
    for snr, drop in POINTS:
        overall = []
        for mode in MODES:
            pairs = []
            for ru, size in product(SLOTS, LENGTHS):
                samples = []
                for slot, mask in product(range(SLOTS[ru]), range(16)):
                    cell = snr, drop, ru, mode, slot, mask
                    uid = cells[cell][0]
                    row = profiles[uid, size]
                    weight = MASKS[mask] * (16 // SLOTS[ru])
                    samples.append((weight, row))
                    if ru == 242:
                        ref = exact[cell][0]
                        pairs.append((weight, dict(shared=uid == ref, approx_per=row["holdout_per"],
                                                   exact_per=profiles[ref, size]["holdout_per"])))
                if sum(w for w, _ in samples) != WEIGHT:
                    raise ValueError("Unbalanced mask or slot weights")
                breakdown.append(dict(snr_db=snr, drop_db=drop, ru=ru, mode=mode, bytes=size,
                                      **summarize(samples, "holdout_per", methods)))
                overall.extend(samples)
            all_pairs.extend(pairs)
            checks.append(dict(snr_db=snr, drop_db=drop, mode=mode, **compare_exact(pairs)))
        numerators[snr, drop] = sum(w*r["holdout_errors"] for w, r in overall)
        points.append(dict(snr_db=snr, drop_db=drop, **summarize(overall, "holdout_per", methods)))
    return points, breakdown, checks, numerators, compare_exact(all_pairs)


def select(points, numerators):
    # 保留整数，避免 12 个点中居中的两点因浮点误差被误判为不等距。
    candidates = [p for p in POINTS if p[1] != 0]
    twice_median = sum(sorted(numerators[p] for p in candidates)[5:7])
    denominator = WEIGHT * len(MODES) * len(SLOTS) * len(LENGTHS) * TRIALS["holdout"]

    def order(p):
        s, d = p
        return abs(2*numerators[p] - twice_median), (s-22)**2 + (d-3)**2, s, d

    ranking = sorted(candidates, key=order)
    for row in points:
        p = row["snr_db"], row["drop_db"]
        delta, radial, _, _ = order(p)
        row.update(holdout_per=numerators[p]/denominator, median_per=twice_median/(2*denominator),
                   distance_to_median=delta/(2*denominator), distance_to_22_3=math.sqrt(radial),
                   rank=ranking.index(p)+1 if p in ranking else None, selected=int(p == ranking[0]))
    return next(row for row in points if row["selected"])


def main(out=OUT):
    inputs = [out / name for name in ("channel15_phy.csv", "channel15_phy_holdout.csv",
                                      "channel15_phy_exact242.csv", "channel15_slots242.txt")]
    inputs += [PHY / "rbir.csv", PHY / "awgn.csv", Path(__file__)]
    hashes = {p.name: digest(p) for p in inputs}
    profiles, calibration, holdout, seeds = {}, {}, {}, {}
    regular = grid(profiles)
    exact = grid(profiles, exact_plans(inputs[3]))
    source_rows = [read_table(inputs[0], regular, "calibration", calibration, seeds),
                   read_table(inputs[1], regular, "holdout", holdout, seeds),
                   read_table(inputs[2], exact, "holdout", holdout, seeds)]
    if len(seeds) * len(LENGTHS) != len(calibration) + len(holdout):
        raise ValueError("Seed or sample count mismatch")
    rows = compare(profiles, calibration, holdout, rbir_curves(inputs[4], inputs[5]))
    points, breakdown, checks, numerators, reference = aggregate(regular, exact, rows)
    selected = select(points, numerators)
    if any(digest(p) != hashes[p.name] for p in inputs):
        raise ValueError("Input changed during analysis")
    manifest = dict(input_sha256=hashes, input_rows=dict(zip(hashes, source_rows)), exact242=reference,
                    command="python -B tools/channel15_link_analysis.py",
                    unique_profiles=dict(calibration=len(calibration)//4, holdout_including_exact=len(holdout)//4),
                    trials_per_profile=TRIALS, local_mask_multiplicities=MASKS, selected=selected,
                    rule="Equal RU, mode, length, slot within RU, and 70 global masks. Rank D>0 by "
                         "absolute distance from holdout median, Euclidean distance to (22,3), SNR, D.",
                    intervals="Pointwise Wilson 95% for each profile and length. Shared aliases and "
                              "nested packet prefixes are not independent samples. Empty calibration "
                              "fields mean an exact-only profile.",
                    comparison="PER in [0,1]. Bias, MAE and maximum absolute error in percentage points "
                               "against full-codeword holdout. RBIR nominal uses payload bits only. "
                               "RU242 bias = approximate minus exact. Identical profiles share trials.",
                    outputs={})
    for label, data in (("selection", points), ("breakdown", breakdown), ("profiles", list(rows.values())),
                        ("exact242", checks)):
        path = out / f"channel15_link_{label}.csv"
        with path.open("w", encoding="ascii", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=data[0], lineterminator="\n")
            writer.writeheader()
            writer.writerows(data)
        manifest["outputs"][path.name] = dict(rows=len(data), sha256=digest(path))
    (out / "channel15_link_manifest.json").write_text(json.dumps(manifest, indent=2)+"\n", encoding="utf-8")
    print(json.dumps(selected))


if __name__ == "__main__":
    main()
