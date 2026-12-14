"""校验信道参数的 15 个场景，按种子统计单方案均值与配对差，并输出分组柱图。"""
import argparse
import csv
import hashlib
import json
import math
import statistics
from itertools import combinations, product
from pathlib import Path

SNRS = (22, 25, 28)
DROPS = (0, 1, 3, 6, 9)
POINTS = tuple(product(SNRS, DROPS))
N_SEEDS = 30
# 配对差为后者减前者。主方案放在最后，使所有与其相关的差值方向一致。
SCHEMES = ("BENCHMARK", "RRU_AWARE", "DRU_AWARE", "HYBRID_PLAN", "HYBRID")
RADIOS = ("BENCHMARK", "RRU_AWARE", "DRU_AWARE", "HYBRID")
AC = ("vo", "vi", "be", "bk")
ID = ("snr_db", "drop_db", "seed", "scheme")
MAIN = (
    "offered_mbps", "total_goodput_mbps", "timely_goodput_mbps", "deadline_violation",
    "e2e_avg_ms", "vo_p99_ms", "vi_p99_ms", "vo_deadline_violation", "vi_deadline_violation",
    "first_failure_ratio", "wireless_failure_ratio", "wireless_retrans_ratio",
    "retry_drop_ratio", "unresolved_ratio", "queue_delta_bits", "hybrid_share", "layout_tie_share",
    "optical_avg_us", "pon_budget_mismatch", "pon_overgrant_waste_ratio",
    "pon_underrequest_ratio", "pon_clip_spill_ratio", "pon_undergrant_spill_ratio",
    "be_p99_ms", "bk_p99_ms", "be_deadline_violation", "bk_deadline_violation",
    "unique_mixed_share", "active_mixed_share", "nonempty_unserved_ratio",
)
# 与 ExperimentExporter.computeCi95 一致，以有效种子数减一为自由度。
T975 = (
    math.nan, 12.70620, 4.30265, 3.18245, 2.77645, 2.57058, 2.44691, 2.36462, 2.30600, 2.26216,
    2.22814, 2.20099, 2.17881, 2.16037, 2.14479, 2.13145, 2.11991, 2.10982, 2.10092, 2.09302,
    2.08596, 2.07961, 2.07387, 2.06866, 2.06390, 2.05954, 2.05553, 2.05183, 2.04841, 2.04523,
)


def interval(samples):
    values = [v for v in samples if math.isfinite(v)]
    n = len(values)
    if n < 2:
        return n, values[0] if n else math.nan, math.nan, math.nan
    mean = statistics.fmean(values)
    half = T975[n - 1] * statistics.stdev(values) / math.sqrt(n)
    return n, mean, mean - half, mean + half


def check_equal(a, b, where):
    if not (math.isclose(a, b, rel_tol=1e-9, abs_tol=1e-11) or math.isnan(a) and math.isnan(b)):
        raise ValueError(f"{where}: {a} != {b}")


def validate_row(key, row):
    def ratio(metric, num, den):
        check_equal(row[metric], num / den if den else math.nan, (key, metric))

    for metric, x in row.items():
        if math.isinf(x) or (metric.endswith(("_ratio", "_share", "_violation", "_mismatch"))
                             and math.isfinite(x) and not 0 <= x <= 1):
            raise ValueError(f"{key}, invalid {metric}: {x}")
    generated = delivered = dropped = missed = 0
    for ac in AC:
        g, d, r = (row[f"{ac}_{name}"] for name in ("generated", "delivered", "retry_dropped"))
        if not (0 <= d + r <= g and min(d, r) >= 0):
            raise ValueError(f"{key}, {ac} packet balance")
        if g:
            missed += g * row[f"{ac}_deadline_violation"]
        generated += g
        delivered += d
        dropped += r
    ratio("deadline_violation", missed, generated)
    ratio("retry_drop_ratio", dropped, generated)
    ratio("unresolved_ratio", generated - delivered - dropped, generated)
    ratio("wireless_retrans_ratio", row["wireless_retries"], row["wireless_attempts"])
    if math.isfinite(row["e2e_avg_ms"]) != bool(delivered):
        raise ValueError(f"{key}, inconsistent delay sample")
    check_equal(row["total_goodput_mbps"], sum(row[f"{ac}_goodput_mbps"] for ac in AC), key)
    if not (0 <= row["direct_bits"] <= row["granted_bits"] <= row["requested_bits"] <= row["scheduled_bits"]
            and row["direct_bits"] <= row["actual_arrival_bits"] <= row["scheduled_bits"]):
        raise ValueError(f"{key}, grant bounds")
    ratio("pon_budget_mismatch", row["pon_budget_error_bits"], row["pon_budget_union_bits"])
    if row["actual_arrival_bits"]:
        check_equal(row["pon_undergrant_spill_ratio"],
                    row["pon_underrequest_ratio"] + row["pon_clip_spill_ratio"], key)
    if key[-1] == "HYBRID_PLAN":
        check_equal(row["requested_bits"], row["scheduled_bits"], key)
    decisions = sum(row["layout_" + layout] for layout in ("rru_rru", "dru_dru", "dru_rru", "rru_dru"))
    leaves = sum(row[f"allocations_ru{ru}"] * 2**k
                 for k, ru in enumerate((52, 106, 242, 484)))
    check_equal(sum(row[f"{ac}_leaf_share"] for ac in AC), leaves / (32 * decisions), key)
    check_equal(sum(row[f"{ac}_allocations_ru484"] for ac in AC), row["allocations_ru484"], key)
    if leaves > 32 * decisions or row["active_mixed_share"] > row["hybrid_share"]:
        raise ValueError(f"{key}, invalid radio occupancy")


def load_runs(path):
    runs = {}
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        header = reader.fieldnames or []
        if len(set(header)) != len(header) or not set(ID + MAIN).issubset(header):
            raise ValueError("Missing or duplicate channel15 columns")
        metrics = [k for k in header if k not in ID]
        for line in reader:
            if None in line or None in line.values():
                raise ValueError(f"Unexpected field count on line {reader.line_num}")
            key = (float(line["snr_db"]), float(line["drop_db"]), int(line["seed"]), line["scheme"])
            if key in runs or key[:2] not in POINTS or key[-1] not in SCHEMES:
                raise ValueError(f"Duplicate or unexpected key: {key}")
            row = {k: float(line[k] or math.nan) for k in metrics}
            validate_row(key, row)
            runs[key] = row
    seeds = sorted({key[2] for key in runs})
    if seeds != list(range(1, N_SEEDS + 1)) or len(runs) != len(POINTS) * N_SEEDS * len(SCHEMES):
        raise ValueError(f"Incomplete grid: {len(runs)} rows from {len(seeds)} seeds")
    radio_fields = [m for m in metrics if m.startswith(("wireless_", "hit_fraction_", "layout_"))
                    or m.startswith("allocations_")
                    or m.endswith(("_retry_dropped", "_decode_failure_ratio", "_unserved_ratio",
                                   "_leaf_share", "_allocations_ru484", "_mixed_share"))
                    or m in ("scheduled_bits", "actual_arrival_bits", "hybrid_share",
                             "retry_drop_ratio", "first_failure_ratio", "queue_delta_bits")]
    for seed in seeds:
        ref = runs[SNRS[0], DROPS[0], seed, "BENCHMARK"]
        for snr, drop in POINTS:
            for scheme in SCHEMES:
                key = snr, drop, seed, scheme
                for field in ("offered_mbps", "vo_generated", "vi_generated", "be_generated", "bk_generated"):
                    check_equal(runs[key][field], ref[field], (key, field))
            for field in radio_fields:
                check_equal(runs[snr, drop, seed, "HYBRID"][field],
                            runs[snr, drop, seed, "HYBRID_PLAN"][field], (snr, drop, seed, field))
    return runs, seeds, metrics


def save_csv(path, header, rows):
    with path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(header)
        for row in rows:
            writer.writerow("" if isinstance(v, float) and math.isnan(v) else v for v in row)


def summarize(folder, runs, seeds, metrics):
    summary, paired, compact = [], [], []
    means = {}
    for snr, drop in POINTS:
        by_scheme = {s: [runs[snr, drop, seed, s] for seed in seeds] for s in SCHEMES}
        for s, trials in by_scheme.items():
            stats = {k: interval(row[k] for row in trials) for k in metrics}
            summary.extend((snr, drop, s, k, *v) for k, v in stats.items())
            means[snr, drop, s] = {k: v[1] for k, v in stats.items()}
            compact.append((snr, drop, s, len(trials),
                            sum(not math.isfinite(r["e2e_avg_ms"]) for r in trials),
                            *(stats[k][1] for k in MAIN), *(stats[k][0] for k in MAIN)))
        for base, treatment in combinations(SCHEMES, 2):
            for k in metrics:
                # 在同一信道点内逐种子相减，无定义的任一端使该对失效。
                diff = (b[k] - a[k] for a, b in zip(by_scheme[base], by_scheme[treatment]))
                paired.append((snr, drop, base, treatment, k, *interval(diff)))
    save_csv(folder / "channel15_summary.csv",
             ("snr_db", "drop_db", "scheme", "metric", "n", "mean", "ci95_low", "ci95_high"), summary)
    save_csv(folder / "channel15_paired.csv",
             ("snr_db", "drop_db", "base", "treatment", "metric", "n", "mean_delta", "ci95_low", "ci95_high"),
             paired)
    save_csv(folder / "channel15_compact.csv",
             ("snr_db", "drop_db", "scheme", "seeds", "zero_delivery_seeds", *MAIN, *(k + "_n" for k in MAIN)),
             compact)
    return means


def figures(experiment, means, skill):
    from plot_shdars import ROOT, STYLE, load_plot_style, plt, MaxNLocator

    style = load_plot_style(skill)
    prop, font = style.apply_fttr_style(STYLE)
    styles = {
        "BENCHMARK": ("Benchmark", "orange", False),
        "RRU_AWARE": ("RRU-Aware", "blue", False),
        "DRU_AWARE": ("DRU-Aware", "purple", False),
        "HYBRID": ("Hybrid", "teal", False),
        "HYBRID_PLAN": ("Hybrid-Plan", "gold", True),
    }
    exports = []

    def grouped(snr, metric, ylabel, scale, schemes):
        fig, ax = plt.subplots(figsize=style.WIDE_BAR_FIGSIZE, layout="constrained")
        handles, labels = [], []
        width = 0.82 / len(schemes)
        values = []
        for i, scheme in enumerate(schemes):
            label, role, hatch = styles[scheme]
            heights = [scale * (link[scheme, d] if snr is None else means[snr, d, scheme][metric])
                       for d in DROPS]
            if any(v < 0 for v in heights):
                raise ValueError(f"Negative value for {metric}")
            values.extend(v for v in heights if math.isfinite(v))
            positions = [j + width * (i - (len(schemes) - 1) / 2) for j in range(len(DROPS))]
            handles.append(style.draw_styled_bars(ax, positions, heights, width=width,
                                                   color=style.LAB_COLORS[role], hatched=hatch))
            labels.append(label)
        if not values:
            raise ValueError(f"No finite data for {metric}, SNR {snr}")
        style.configure_bar_axes(ax)
        ax.set_xticks(range(len(DROPS)), DROPS)
        ax.set(xlim=(-0.53, len(DROPS) - 0.47), xlabel="受扰频段信干噪比降幅 (dB)", ylabel=ylabel)
        # 比例图统一使用完整百分比刻度，避免换图时误读变化幅度。
        ticks = (list(range(0, 101, 20)) if scale == 100 else
                 MaxNLocator(nbins=6, steps=[1, 2, 2.5, 5, 10]).tick_values(0, max(values) * 1.05 or 1))
        ax.set_yticks(ticks)
        ax.set_ylim(0, ticks[-1])
        style.place_top_legend(ax, handles, labels, is_bar=True, fontsize=10, columnspacing=0.65)
        name = f"snr{snr}_{metric}" if snr is not None else "link_holdout_per"
        png, = style.finalize_and_save(fig, experiment / "figure" / name, prop=prop, ft_font=font, dpi=300)
        exports.append(dict(file=png.name, snr_db=snr, drop_db=DROPS, metric=metric, scale=scale,
                            schemes=schemes, sha256=hashlib.sha256(png.read_bytes()).hexdigest()))

    selection = experiment / "csv" / "channel15_link_selection.csv"
    with selection.open(encoding="utf-8", newline="") as stream:
        link = {(int(t["snr_db"]), int(t["drop_db"])): float(t["holdout_per"])
                for t in csv.DictReader(stream)}
    for snr, role in zip(SNRS, ("teal", "orange", "purple")):
        styles[snr] = (f"SNR = {snr} dB", role, False)
    grouped(None, "holdout_per", "独立链路误包率 (%)", 100, SNRS)
    for snr in SNRS:
        grouped(snr, "wireless_retrans_ratio", "无线重传占比 (%)", 100, RADIOS)
        grouped(snr, "timely_goodput_mbps", "按时有效吞吐量 (Mb/s)", 1, RADIOS + ("HYBRID_PLAN",))
    table = experiment / "csv" / "channel15_summary.csv"
    manifest = dict(source=table.name, sha256=hashlib.sha256(table.read_bytes()).hexdigest(),
                    style=STYLE.relative_to(ROOT).as_posix(), dpi=300, statistic="seed_mean",
                    link_source=selection.name, link_sha256=hashlib.sha256(selection.read_bytes()).hexdigest(),
                    link_statistic="equal-weight holdout PER", missing="gap", figures=exports)
    (table.parent / "channel15_figures.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {len(exports)} figures.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("experiment", type=Path, help="Experiment root containing csv/channel15_runs.csv")
    parser.add_argument("--tables-only", action="store_true", help="Skip plotting")
    parser.add_argument("--skill-dir", type=Path, default=Path.home() / ".codex/skills/fttr_plot")
    args = parser.parse_args()
    folder = args.experiment / "csv"
    runs, seeds, metrics = load_runs(folder / "channel15_runs.csv")
    means = summarize(folder, runs, seeds, metrics)
    print(f"Checked {len(runs)} runs, {len(seeds)} paired seeds, {len(metrics)} metrics.")
    if not args.tables_only:
        figures(args.experiment, means, args.skill_dir)


if __name__ == "__main__":
    main()
