"""Render Chapter 3 controlled comparisons from the per-scenario means."""
import argparse
import csv
import importlib.util
import json
import math
import sys
from pathlib import Path

import matplotlib

matplotlib.use("Agg")

import matplotlib.pyplot as plt
from matplotlib.ticker import MaxNLocator

ROOT = Path(__file__).resolve().parents[1]
STYLE = ROOT / "assets" / "publication.mplstyle"
DEFAULT_INPUT = Path(".codex-tmp", "shdars-quick")
WIRELESS = (
    ("DRU_PREDICT", "DRU", "teal", "s"),
    ("RRU_PREDICT", "RRU", "orange", "^"),
)
PREGRANTS = (
    ("DRU_PREDICT", "Predict", "teal", "s"),
    ("DRU_PLAN", "Plan", "orange", "^"),
)
ALL_GRANTS = PREGRANTS + (("DRU_REPORT", "Report", "purple", "D"),)
SWEEPS = {
    "interference": ("单个 20 MHz 子带受干扰概率 (%)", 100.0, 10),
    "cesm": ("受扰子带信干噪比降幅 (dB)", 1.0, 2),
    "strength": ("受扰子带信干噪比降幅 (dB)", 1.0, 2),
    "capacity": ("光侧上行速率 (Gb/s)", 1.0, 2.5),
}
FIGURES = (
    ("01_wireless_failure", "interference", "wireless_failure_ratio", "无线译码失败率 (%)", 100, WIRELESS),
    ("02_forecast_rmse", "interference", "forecast_rmse_packets", "到达量预测均方根误差 (包)", 1, PREGRANTS),
    ("03_strength_failure", "strength", "wireless_failure_ratio", "无线译码失败率 (%)", 100, WIRELESS),
    ("03b_cesm_failure", "cesm", "wireless_failure_ratio", "无线译码失败率 (%)", 100, WIRELESS),
    ("04_grant_waste", "capacity", "pon_overgrant_waste_ratio", "预授权空置率 (%)", 100, PREGRANTS),
    ("05_optical_delay", "capacity", "optical_avg_us", "平均光段时延 (μs)", 1, ALL_GRANTS),
)


def load_plot_style(skill_dir):
    source = skill_dir / "scripts" / "fttr_plot_style.py"
    spec = importlib.util.spec_from_file_location("fttr_plot_style", source)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def sweep_ticks(summary, scale, step):
    measured = {}
    for x, _, _ in summary:
        position = round(x * scale / step)
        if math.isclose(x * scale, position * step, abs_tol=1e-9):
            measured[position] = x
    if not measured:
        return [], []
    positions = range(min(measured), max(measured) + 1)
    return [position * step for position in positions], [measured.get(position) for position in positions]


def curves_overlap(values, previous, tolerance):
    gaps = [abs(a - b) for a, b in zip(values, previous) if math.isfinite(a) and math.isfinite(b)]
    return bool(gaps) and sum(gap <= tolerance for gap in gaps) / len(gaps) >= 2 / 3


def plot_metric(summary, ticks, samples, xlabel, metric, ylabel, scale, schemes, style):
    series = []
    for scheme, label, role, marker in schemes:
        values = [summary.get((x, scheme, metric), math.nan) * scale for x in samples]
        if any(math.isfinite(value) for value in values):
            series.append(((label, role, marker), values))
    if not series:
        return None

    finite = [value for _, values in series for value in values if math.isfinite(value)]
    low, high = min(finite), max(finite)
    span = high - low or max(abs(high) * 0.15, 1.0)
    limits = MaxNLocator(nbins=5, steps=[1, 2, 2.5, 5, 10]).tick_values(
        max(0.0, low - 0.05 * span), high + 0.08 * span if high else 1.0
    )
    axis_range = limits[-1] - limits[0]
    tolerance = 0.036 * axis_range

    fig, ax = plt.subplots()
    handles = []
    dashed_count = 0
    for idx, ((label, role, marker), values) in enumerate(series):
        color = style.LAB_COLORS[role]
        if any(curves_overlap(values, previous, tolerance) for _, previous in series[:idx]):
            appearance = style.hollow_line_style(
                color, marker, linestyle=(1.7 * dashed_count, (4.2, 2.8)),
                target_size=min(8.4, 7.4 + 0.5 * dashed_count), zorder=3.2 + 0.1 * dashed_count,
            )
            dashed_count += 1
        else:
            appearance = style.solid_line_style(color, marker, target_size=6.2)
        handle, = ax.plot(ticks, values, label=label, **appearance)
        handles.append(handle)
    style.configure_line_axes(ax)
    ax.set_xticks(ticks)
    ax.set_yticks(limits)
    # Keep markers near zero fully inside the frame without adding negative ticks.
    ax.set_ylim(min(limits[0], low - 0.025 * axis_range), limits[-1])
    ax.set(xlabel=xlabel, ylabel=ylabel)
    style.place_legend_auto(ax, handles, [line.get_label() for line in handles], fontsize=10)
    return fig


def build_figures(summaries, style):
    for name, suite, metric, ylabel, factor, schemes in FIGURES:
        if suite not in summaries:
            continue
        xlabel, scale, step = SWEEPS[suite]
        summary = summaries[suite]
        ticks, samples = sweep_ticks(summary, scale, step)
        yield name, plot_metric(summary, ticks, samples, xlabel, metric, ylabel, factor, schemes, style)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, default=DEFAULT_INPUT,
                        help=f"Experiment directory (default: {DEFAULT_INPUT.as_posix()})")
    parser.add_argument("--skill-dir", type=Path, default=Path.home() / ".codex/skills/fttr_plot",
                        help="Directory containing the fttr_plot skill")
    parser.add_argument("--svg", action="store_true", help="Export SVG as well as PNG")
    args = parser.parse_args()

    if not (args.skill_dir / "scripts" / "fttr_plot_style.py").is_file():
        parser.error(f"fttr_plot helper is missing under {args.skill_dir}; set --skill-dir")
    if not STYLE.is_file():
        parser.error(f"Project plotting style is missing: {STYLE}")

    csv_dir = args.input / "csv" if (args.input / "csv").is_dir() else args.input
    experiment = csv_dir.parent if csv_dir.name == "csv" else csv_dir
    summary_file = csv_dir / "summary_ci95_results.csv"
    snapshot = json.loads((csv_dir / "config_snapshot.json").read_text(encoding="utf-8"))
    seeds = snapshot.get("paired_seeds", 0)

    summaries = {}
    with summary_file.open(encoding="utf-8-sig", newline="") as stream:
        for row in csv.DictReader(stream):
            if row["sweep_value"]:
                key = (float(row["sweep_value"]), row["scheme"], row["metric"])
                summaries.setdefault(row["suite"], {})[key] = float(row["mean"] or math.nan)

    style = load_plot_style(args.skill_dir)
    exported = []
    out = experiment / "figure"
    with plt.rc_context():
        prop, font = style.apply_fttr_style(STYLE)
        for name, figure in build_figures(summaries, style):
            if figure is None:
                continue
            files = style.finalize_and_save(
                figure, out / name, prop=prop, ft_font=font, save_svg=args.svg,
                metadata={"Description": f"FTTR uplink simulation with {seeds} paired seeds."},
            )
            exported.append(files[0].name)

    manifest = {
        "data_type": "simulated",
        "paired_seeds": seeds,
        "smoothing": "none",
        "source_csv": summary_file.relative_to(experiment).as_posix(),
        "style_preset": STYLE.relative_to(ROOT).as_posix(),
        "formats": ["png", "svg"] if args.svg else ["png"],
        "figures": exported,
    }
    (csv_dir / "figure_manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {len(exported)} PNG figures in {out}")


if __name__ == "__main__":
    main()
