"""Render standalone SH-DARS sweep figures from the exported simulation CSV."""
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
from matplotlib.transforms import Bbox

ROOT = Path(__file__).resolve().parents[1]
STYLE = ROOT / "assets" / "publication.mplstyle"
DEFAULT_INPUT = Path(".codex-tmp", "shdars-quick")
SCHEME_STYLES = {
    "B1": ("B1", "orange", "^"),
    "B2": ("B2", "purple", "D"),
    "B3": ("B3", "gold_line", "o"),
    "B4": ("B4", "blue", "^"),
    "SH_DARS": ("SH-DARS", "teal", "s"),
}
SUITE_SPECS = {
    "freq_selectivity": ("01_freq_selectivity", "Frequency-selective fading SD (dB)", 1.0, 2),
    "csi_aging_obss": ("02_csi_aging_obss", "Adjacent-SFU 20 MHz OBSS probability (%)", 100.0, 8),
    "psd_edge_ratio": ("03_psd_edge_ratio", "6 GHz LPI PSD-limited edge STA ratio (%)", 100.0, 25),
    "scale_pon_load": ("04_scale_pon_load", r"STAs per SFU ($R_{\mathrm{PON}}$ = 2.5 Gb/s)", 1.0, 4),
}
SWEEP_METRICS = (
    ("vi_p99_ms", "VI P99 end-to-end delay (ms)", 1.0),
    ("vi_deadline_violation", "VI deadline violation ratio (%)", 100.0),
    ("wireless_retrans_ratio", "Wireless decode failure ratio (%)", 100.0),
    ("pon_pregrant_mismatch", "PON pre-grant mismatch ratio (%)", 100.0),
)
PON_METRICS = (
    ("vi_spill_ratio", "VI spillover ratio (%)", ("B4", "SH_DARS")),
    ("pon_overgrant_waste_ratio", "PON over-grant waste ratio (%)", ("B1", "SH_DARS")),
)
MODES = (
    ("mode_rru_only_ratio", "RRU + RRU", "orange", False),
    ("mode_hybrid_ratio", "Hybrid", "teal", False),
    ("mode_dru_only_ratio", "DRU + DRU", "purple", True),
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


def place_line_legend(ax, handles, style):
    labels = [handle.get_label() for handle in handles]
    for corner in ("upper right", "upper left", "lower right", "lower left"):
        legend = style.place_inside_legend(ax, handles, labels, loc=corner, fontsize=10)
        ax.figure.canvas.draw()
        box = legend.get_window_extent()
        padding = 5 * ax.figure.dpi / 72
        exclusion = Bbox.from_extents(box.x0 - padding, box.y0 - padding, box.x1 + padding, box.y1 + padding)
        paths = [line.get_transform().transform_path(line.get_path()) for line in handles]
        if (
            ax.bbox.contains(box.x0, box.y0)
            and ax.bbox.contains(box.x1, box.y1)
            and not any(path.intersects_bbox(exclusion, filled=False) for path in paths)
            and not any(exclusion.contains(x, y) for path in paths for x, y in path.vertices)
        ):
            return
        legend.remove()
    style.place_top_legend(ax, handles, labels, fontsize=10)


def plot_metric(summary, ticks, samples, xlabel, metric, ylabel, scale, schemes, style):
    series = []
    for scheme in schemes:
        values = [summary.get((x, scheme, metric), math.nan) * scale for x in samples]
        if any(math.isfinite(value) for value in values):
            series.append((scheme, values))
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
    for idx, (scheme, values) in enumerate(series):
        label, role, marker = SCHEME_STYLES[scheme]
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
    place_line_legend(ax, handles, style)
    return fig


def plot_mode_share(summary, ticks, samples, xlabel, step, style):
    shares = [
        [summary.get((sample, "SH_DARS", metric), math.nan) * 100 for metric, _, _, _ in MODES]
        for sample in samples
    ]
    complete = [all(math.isfinite(value) for value in row) for row in shares]
    if not any(complete):
        return None

    fig, ax = plt.subplots()
    handles, labels = [], []
    bottom = [0.0] * len(ticks)
    for idx, (_, label, role, hatched) in enumerate(MODES):
        values = [row[idx] if valid else math.nan for row, valid in zip(shares, complete)]
        handles.append(style.draw_styled_bars(
            ax, ticks, values, width=step * 0.55, bottom=bottom,
            color=style.LAB_COLORS[role], hatched=hatched,
        ))
        labels.append(label)
        bottom = [a + b for a, b in zip(bottom, values)]
    style.configure_bar_axes(ax, y_step=25)
    ax.set_xticks(ticks)
    ax.set_ylim(0, 100)
    ax.set(xlabel=xlabel, ylabel="Active SFU mode share (%)")
    style.place_top_legend(ax, handles, labels, fontsize=10, is_bar=True)
    return fig


def build_figures(summaries, style):
    breakdown = "psd_edge_ratio" if "psd_edge_ratio" in summaries else next(
        (suite for suite in SUITE_SPECS if suite in summaries), None
    )
    for suite, (prefix, xlabel, scale, step) in SUITE_SPECS.items():
        if suite not in summaries:
            continue
        summary = summaries[suite]
        ticks, samples = sweep_ticks(summary, scale, step)
        for metric, ylabel, factor in SWEEP_METRICS:
            yield f"{prefix}_{metric}", plot_metric(
                summary, ticks, samples, xlabel, metric, ylabel, factor, SCHEME_STYLES, style
            )
        if suite == breakdown:
            yield f"{prefix}_shdars_mode_share", plot_mode_share(summary, ticks, samples, xlabel, step, style)
            for metric, ylabel, schemes in PON_METRICS:
                yield f"{prefix}_{metric}", plot_metric(
                    summary, ticks, samples, xlabel, metric, ylabel, 100.0, schemes, style
                )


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
                metadata={"Description": f"SH-DARS simulation with {seeds} paired seeds."},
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
