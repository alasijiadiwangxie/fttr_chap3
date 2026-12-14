"""绘制 SH-DARS 主选档实验的六张单指标图。"""
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path

from plot_shdars import ROOT, STYLE, load_plot_style, plot_metric

SH = ("SH_DARS", "SH-DARS", "teal", "s")
BENCHMARK = ("BENCHMARK", "Benchmark", "orange", "^")
DARS = ("DARS", "DARS", "purple", "D")
AWARE = ("RRU_AWARE", "RRU-Aware", "blue", "D")
RAW = ("SH_DARS_RAW", "SH-DARS-Raw", "gold_line", "D")

# 明确选取 TARGET_PER 分组，不能把固定 MCS 8 对照或其他场景混入同一条线。
SWEEPS = {
    "fading": ("频率选择性衰落标准差 (dB)", list(range(0, 9, 2))),
    "strength": ("受扰频段信干噪比降幅 (dB)", list(range(0, 13, 2))),
    "blocks": ("第二子块受扰的 20 MHz 频段数", list(range(5))),
}
FIGURES = (
    ("01_fading_vo_p99", "fading", "vo_p99_ms", "VO 端到端时延 P99 (ms)", 1, (SH, BENCHMARK, DARS)),
    ("02_fading_vi_p99", "fading", "vi_p99_ms", "VI 端到端时延 P99 (ms)", 1, (SH, BENCHMARK, DARS)),
    ("03_fading_retries", "fading", "wireless_retrans_ratio", "无线重传比例 (%)", 100, (SH, BENCHMARK, DARS)),
    ("04_strength_retries", "strength", "wireless_retrans_ratio", "无线重传比例 (%)", 100, (SH, BENCHMARK, AWARE)),
    ("05_strength_budget", "strength", "pon_budget_mismatch", "PON 预算错配率 (%)", 100, (SH, BENCHMARK, RAW)),
    ("06_blocks_hybrid", "blocks", "hybrid_share", "混合布局占比 (%)", 100, (SH,)),
)


def load_means(source):
    summaries = {suite: {} for suite in SWEEPS}
    with source.open(encoding="utf-8-sig", newline="") as stream:
        for row in csv.DictReader(stream):
            suite = row["suite"]
            if suite not in summaries:
                continue
            key = (float(row["sweep_value"]), row["scheme"], row["metric"])
            if key in summaries[suite]:
                raise ValueError(f"Duplicate summary for {suite} {key}")
            summaries[suite][key] = float(row["mean"] or math.nan)
    return summaries


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("experiment", type=Path, help="Experiment root containing csv/")
    parser.add_argument("--skill-dir", type=Path, default=Path.home() / ".codex/skills/fttr_plot")
    args = parser.parse_args()
    csv_dir = args.experiment / "csv"
    source = csv_dir / "summary_ci95_results.csv"
    snapshot = json.loads((csv_dir / "config_snapshot.json").read_text(encoding="utf-8"))
    summaries = load_means(source)
    style = load_plot_style(args.skill_dir)
    prop, font = style.apply_fttr_style(STYLE)
    out = args.experiment / "figure"
    exported = []
    for name, suite, metric, ylabel, scale, schemes in FIGURES:
        xlabel, ticks = SWEEPS[suite]
        values = summaries[suite]
        for scheme, *_ in schemes:
            points = [values.get((t, scheme, metric), math.nan) for t in ticks]
            if not any(math.isfinite(v) for v in points):
                raise ValueError(f"No data for {suite} {scheme} {metric}")
            if any(v < 0 or (scale == 100 and v > 1) for v in points):
                raise ValueError(f"Invalid source unit for {suite} {scheme} {metric}")
        fig = plot_metric(values, ticks, ticks, xlabel, metric, ylabel, scale, schemes, style)
        png, = style.finalize_and_save(fig, out / name, prop=prop, ft_font=font, dpi=300)
        exported.append({"file": png.name, "suite": suite, "metric": metric, "scale": scale,
                         "schemes": [s[0] for s in schemes], "ticks": ticks,
                         "sha256": hashlib.sha256(png.read_bytes()).hexdigest()})
    manifest = {
        "data_type": "simulated", "paired_seeds": snapshot["paired_seeds"],
        "source_csv": source.relative_to(args.experiment).as_posix(),
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "style_preset": STYLE.relative_to(ROOT).as_posix(), "dpi": 300,
        "smoothing": "none", "missing": "gap", "figures": exported,
    }
    (csv_dir / "figure_manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {len(exported)} PNG figures in {out}")


if __name__ == "__main__":
    main()
