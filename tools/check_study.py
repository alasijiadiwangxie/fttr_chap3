"""Cross-check the paired SH-DARS study, using only exported CSV and the snapshot."""
import argparse
import csv
import json
import math
import statistics
from collections import defaultdict
from pathlib import Path

POLICIES = ("BENCHMARK", "RRU_AWARE", "DARS", "SH_DARS_RAW", "SH_DARS")


def require(ok, where):
    if not ok:
        raise ValueError(f"Inconsistent study output: {where}")


def equal(a, b):
    return a == b or math.isclose(a, b, abs_tol=1e-11, rel_tol=1e-9)


def compare_summary(path, groups, paired):
    rows = 0
    with path.open(encoding="utf8") as stream:
        for row in csv.DictReader(stream):
            jobs = groups[row["suite"], row["scenario"]]
            name = row["metric"]
            values = []
            for run in jobs.values():
                if paired:
                    a, b = run[row["base"]][name], run[row["treatment"]][name]
                    if a and b:
                        values.append(float(b) - float(a))
                else:
                    v = run[row["scheme"]][name]
                    if v:
                        values.append(float(v))
            col = "mean_delta" if paired else "mean"
            require(len(values) == int(row["n"]), row)
            if values:
                mu = statistics.fmean(values)
                require(equal(mu, float(row[col])), row)
                if len(values) == 30:
                    half = 2.04523 * statistics.stdev(values) / math.sqrt(30)
                    require(equal(mu-half, float(row["ci95_low"])) and equal(mu+half, float(row["ci95_high"])), row)
            else:
                require(not row[col], row)
            rows += 1
    return rows


def verify(root):
    folder = root / "csv"
    snap = json.loads((folder / "config_snapshot.json").read_text(encoding="utf8"))
    require(snap["schemes"] == list(POLICIES), "scheme order")
    points = {(x["suite"], x["scenario"]): x["config"] for x in snap["scenarios"]}
    require(len(points) == len(snap["scenarios"]) == 44, "paired suites")
    groups = defaultdict(lambda: defaultdict(dict))
    seeds = set(range(1, snap["paired_seeds"]+1))
    with (folder / "per_seed_results.csv").open(encoding="utf8") as stream:
        reader = csv.DictReader(stream)
        keys = reader.fieldnames[6:]
        for row in reader:
            name = (row["suite"], row["scenario"])
            run = groups[name][int(row["seed"])]
            require(row["scheme"] not in run, "duplicate trial")
            run[row["scheme"]] = {k: row[k] for k in keys}
    require(points.keys() == groups.keys(), "missing scenarios")
    for name, trials in groups.items():
        cfg = points[name]
        require(set(trials) == seeds, name)
        require(cfg["phy.mcsRule"] == ("FIXED_8" if name[0].endswith("_fixed8") else "TARGET_PER"), name)
        if name[0].endswith("_fixed8"):
            main = points[name[0][:-7], name[1]]
            require([k for k in cfg if cfg[k] != main[k]] == ["phy.mcsRule"], name)
        for seed, run in trials.items():
            require(set(run) == set(POLICIES), name)
            sh, raw = run["SH_DARS"], run["SH_DARS_RAW"]
            for k in keys:
                if k.startswith(("wireless_", "layout_", "hit_fraction_")) or k in {
                    "scheduled_bits", "actual_arrival_bits", "sta_tx_energy_mj", "retry_drop_ratio"}:
                    require(sh[k] == raw[k], (name, seed, k))
            for policy, record in run.items():
                require(record["offered_mbps"] == sh["offered_mbps"], (name, seed, "input"))
                require(float(record["granted_bits"]) <= float(record["requested_bits"])
                        <= float(record["scheduled_bits"]), (name, seed, "budget"))
                if policy in ("BENCHMARK", "SH_DARS_RAW"):
                    require(record["requested_bits"] == record["scheduled_bits"], "raw budget")
                if policy in ("BENCHMARK", "RRU_AWARE", "DARS"):
                    require(record["hybrid_share"] in ("0.0", ""), (name, policy))
                if record["pon_budget_mismatch"]:
                    require(equal(float(record["pon_budget_mismatch"]), float(record["pon_budget_error_bits"])
                                  / float(record["pon_budget_union_bits"])), "mismatch denominator")
                if record["wireless_attempts"] != "0.0":
                    require(equal(float(record["wireless_retrans_ratio"]), float(record["wireless_retries"])
                                  / float(record["wireless_attempts"])), "retry denominator")
            if name[0].startswith("single"):
                require(sh == run["DARS"], "80 MHz must collapse to DARS")
            if name[0].startswith("capacity"):
                reference = groups[name[0], "pon_10.0"][seed]
                for policy, record in run.items():
                    for key in ("wireless_attempts", "wireless_retries", "pon_budget_mismatch"):
                        require(record[key] == reference[policy][key], (name, seed, policy, key))
    summary = compare_summary(folder / "summary_ci95_results.csv", groups, False)
    paired = compare_summary(folder / "paired_ci95_results.csv", groups, True)
    require((summary, paired) == (len(keys)*44*5, len(keys)*44*6), "summary coverage")
    print(f"Verified {len(groups)} scenarios, {len(seeds)} seeds, {summary} summaries, {paired} paired rows.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("study", type=Path)
    verify(parser.parse_args().study)
