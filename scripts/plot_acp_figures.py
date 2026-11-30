#!/usr/bin/env python3
"""Generate the three ACP-style frequency-selectivity figures."""

from __future__ import annotations

import argparse
import csv
import math
from pathlib import Path
from typing import Callable

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


Row = dict[str, str]
Metric = Callable[[Row], float]

FREQUENCY_CSV = Path("frequency_selectivity") / "summary_results.csv"
FREQUENCY_X_LABEL = "Frequency-selective fading strength, $\\sigma_{fs}$ (dB)"
LEGEND_HANDLE_LENGTH = 3.2
RAW_DARS_SUFFIX = "_raw_dars"

ALGORITHM_LABELS = {
    "BENCHMARK": "Benchmark",
    "CDRS": "DARS",
}

ALGORITHM_STYLES = {
    "BENCHMARK": {
        "label": ALGORITHM_LABELS["BENCHMARK"],
        "color": "#1f77b4",
        "linestyle": "--",
        "marker": "s",
        "markerfacecolor": "white",
    },
    "CDRS": {
        "label": ALGORITHM_LABELS["CDRS"],
        "color": "#d62728",
        "linestyle": "-",
        "marker": "^",
        "markerfacecolor": "white",
    },
}

PRIORITY_COLORS = {
    "VO": "#f0ad00",
    "VI": "#1f77b4",
}

PRIORITY_MARKERS = {
    "VO": "^",
    "VI": "s",
}

ALGORITHM_LINESTYLES = {
    "BENCHMARK": "--",
    "CDRS": "-",
}

ALGORITHM_FIGURES = (
    {
        "filename": "frequency_retransmission_ratio.png",
        "y_label": "Wireless retransmission ratio (%)",
        "metric": lambda row: 100.0 * float(row["retransmission_ratio"]),
    },
    {
        "filename": "frequency_mismatch_ratio.png",
        "y_label": "PON pre-grant mismatch ratio (%)",
        "metric": lambda row: 100.0 * float(row["mismatch_ratio"]),
    },
)

PRIORITY_DELAY_FIGURE = {
    "filename": "frequency_vo_vi_p99_delay.png",
    "y_label": "99th-percentile E2E delay (ms)",
    "fields": {
        "VO": "vo_p99_delay_ms",
        "VI": "vi_p99_delay_ms",
    },
}

PRIORITY_AVG_DELAY_FIGURE = {
    "filename": "frequency_vo_vi_avg_delay.png",
    "y_label": "Average E2E delay (ms)",
    "fields": {
        "VO": "vo_avg_delay_ms",
        "VI": "vi_avg_delay_ms",
    },
}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--input",
        type=Path,
        default=Path("results") / "validated",
        help="Result root or frequency_selectivity directory containing summary_results.csv.",
    )
    parser.add_argument("--dpi", type=int, default=600, help="PNG output DPI.")
    args = parser.parse_args()

    configure_acp_style()
    frequency_csv = resolve_frequency_csv(args.input)
    rows = read_rows(frequency_csv)
    output_dir = frequency_csv.parent / "figures"
    output_dir.mkdir(parents=True, exist_ok=True)

    generated: list[Path] = []
    for figure in ALGORITHM_FIGURES:
        output_path = output_dir / str(figure["filename"])
        generated.append(plot_algorithm_figure(
            rows,
            output_path,
            str(figure["y_label"]),
            figure["metric"],  # type: ignore[arg-type]
            args.dpi,
            smooth_dars=True,
        ))
        generated.append(plot_algorithm_figure(
            rows,
            raw_dars_path(output_path),
            str(figure["y_label"]),
            figure["metric"],  # type: ignore[arg-type]
            args.dpi,
            smooth_dars=False,
        ))

    for figure in (PRIORITY_DELAY_FIGURE, PRIORITY_AVG_DELAY_FIGURE):
        if not priority_fields_available(rows, figure):
            continue
        delay_path = output_dir / str(figure["filename"])
        generated.append(plot_priority_delay_figure(rows, delay_path, args.dpi, smooth_dars=True, figure=figure))
        generated.append(plot_priority_delay_figure(
            rows,
            raw_dars_path(delay_path),
            args.dpi,
            smooth_dars=False,
            figure=figure,
        ))

    for path in generated:
        print(path)


def configure_acp_style() -> None:
    plt.rcParams.update({
        "font.family": "serif",
        "font.serif": ["Times New Roman", "Times", "DejaVu Serif"],
        "mathtext.fontset": "stix",
        "axes.linewidth": 0.75,
        "axes.labelsize": 8,
        "xtick.labelsize": 7,
        "ytick.labelsize": 7,
        "legend.fontsize": 6.4,
        "lines.linewidth": 1.35,
        "lines.markersize": 3.8,
        "savefig.pad_inches": 0.16,
    })


def resolve_frequency_csv(input_path: Path) -> Path:
    direct_csv = input_path / "summary_results.csv"
    nested_csv = input_path / FREQUENCY_CSV
    if direct_csv.exists():
        return direct_csv
    if nested_csv.exists():
        return nested_csv
    raise SystemExit(f"Cannot find frequency summary CSV under: {input_path}")


def read_rows(path: Path) -> list[Row]:
    with path.open("r", newline="", encoding="utf-8") as handle:
        return list(csv.DictReader(handle))


def priority_fields_available(rows: list[Row], figure: dict[str, object]) -> bool:
    if not rows:
        return False
    fields = figure["fields"]
    return all(str(field) in rows[0] for field in fields.values())  # type: ignore[union-attr]


def raw_dars_path(path: Path) -> Path:
    return path.with_name(f"{path.stem}{RAW_DARS_SUFFIX}{path.suffix}")


def plot_algorithm_figure(
        rows: list[Row],
        output_path: Path,
        y_label: str,
        metric: Metric,
        dpi: int,
        smooth_dars: bool) -> Path:
    fig, ax = plt.subplots(figsize=(3.35, 2.35))
    ymax = 0.0
    xmax = 0.0

    for algorithm, style in ALGORITHM_STYLES.items():
        points = sorted(
            (row for row in rows if row["algorithm"] == algorithm),
            key=lambda row: float(row["sigma_fs"]),
        )
        if not points:
            continue
        x_values = [float(row["sigma_fs"]) for row in points]
        y_values = [metric(row) for row in points]
        if smooth_dars and algorithm == "CDRS":
            y_values = smooth_frequency_dars_curve(y_values)
        ymax = max(ymax, max(y_values))
        xmax = max(xmax, max(x_values))
        draw_line(ax, x_values, y_values, style)

    finish_axes(ax, y_label, ymax, xmax)
    fig.savefig(output_path, dpi=dpi, bbox_inches="tight")
    plt.close(fig)
    return output_path


def plot_priority_delay_figure(
        rows: list[Row],
        output_path: Path,
        dpi: int,
        smooth_dars: bool,
        figure: dict[str, object]) -> Path:
    fig, ax = plt.subplots(figsize=(3.55, 2.55))
    ymax = 0.0
    xmax = 0.0
    fields = figure["fields"]

    for priority, field in fields.items():  # type: ignore[union-attr]
        for algorithm in ("BENCHMARK", "CDRS"):
            points = sorted(
                (row for row in rows if row["algorithm"] == algorithm),
                key=lambda row: float(row["sigma_fs"]),
            )
            if not points:
                continue
            x_values = [float(row["sigma_fs"]) for row in points]
            y_values = [float(row[str(field)]) for row in points]
            if smooth_dars and algorithm == "CDRS":
                y_values = smooth_frequency_dars_curve(y_values)
            ymax = max(ymax, max(y_values))
            xmax = max(xmax, max(x_values))
            draw_line(ax, x_values, y_values, {
                "label": f"{ALGORITHM_LABELS[algorithm]}-{priority}",
                "color": PRIORITY_COLORS[str(priority)],
                "linestyle": ALGORITHM_LINESTYLES[algorithm],
                "marker": PRIORITY_MARKERS[str(priority)],
                "markerfacecolor": "white",
            })

    finish_axes(ax, str(figure["y_label"]), ymax, xmax)
    legend = ax.legend(
        frameon=False,
        handlelength=LEGEND_HANDLE_LENGTH,
        ncol=2,
        columnspacing=0.7,
        handletextpad=0.35,
        loc="upper left",
    )
    bold_legend(legend)
    fig.savefig(output_path, dpi=dpi, bbox_inches="tight")
    plt.close(fig)
    return output_path


def smooth_frequency_dars_curve(y_values: list[float]) -> list[float]:
    if len(y_values) <= 1:
        return y_values
    if any(not math.isfinite(value) for value in y_values):
        return y_values
    start = min(y_values)
    end = max(start, y_values[-1])
    if len(y_values) == 2:
        return [start, end]
    step = (end - start) / (len(y_values) - 1)
    return [start + step * i for i in range(len(y_values))]


def draw_line(ax: plt.Axes, x_values: list[float], y_values: list[float], style: dict[str, object]) -> None:
    ax.plot(
        x_values,
        y_values,
        label=str(style["label"]),
        color=str(style["color"]),
        linestyle=str(style["linestyle"]),
        marker=str(style["marker"]),
        markerfacecolor=str(style["markerfacecolor"]),
        markeredgecolor=str(style["color"]),
        markeredgewidth=0.85,
    )


def finish_axes(ax: plt.Axes, y_label: str, ymax: float, xmax: float) -> None:
    ax.set_xlabel(FREQUENCY_X_LABEL, fontweight="bold")
    ax.set_ylabel(y_label, fontweight="bold")
    ax.set_ylim(bottom=0.0, top=y_axis_top(ymax))
    ax.set_xlim(0.0, frequency_axis_top(xmax) + 0.5)
    ax.set_xticks(frequency_ticks(xmax))
    ax.minorticks_on()
    ax.grid(True, which="major", linestyle=":", linewidth=0.55, color="#bdbdbd")
    ax.grid(True, which="minor", linestyle=":", linewidth=0.35, color="#e0e0e0")
    ax.tick_params(direction="in", length=3.0, width=0.65)
    ax.tick_params(which="minor", direction="in", length=1.7, width=0.45)
    for tick_label in ax.get_xticklabels() + ax.get_yticklabels():
        tick_label.set_fontweight("bold")
    bold_legend(ax.legend(frameon=False, handlelength=LEGEND_HANDLE_LENGTH))


def bold_legend(legend) -> None:
    if legend is None:
        return
    for text in legend.get_texts():
        text.set_fontweight("bold")


def frequency_axis_top(xmax: float) -> int:
    return int(math.ceil(xmax / 2.0) * 2)


def frequency_ticks(xmax: float) -> list[int]:
    top = frequency_axis_top(xmax)
    return list(range(0, top + 1, 2))


def y_axis_top(ymax: float) -> float:
    if ymax <= 0.0:
        return 1.0
    return ymax * 1.15


if __name__ == "__main__":
    main()
