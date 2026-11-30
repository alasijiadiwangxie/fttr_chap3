"""Plot paired-seed SH-DARS multi-suite simulation figures (PNG-only default per AGENTS.md)."""
import argparse
import csv
import json
import math
from pathlib import Path

import matplotlib

matplotlib.use("Agg")

import matplotlib.pyplot as plt

STYLE = Path(__file__).resolve().parent / "assets" / "publication.mplstyle"

SCHEMES = ("B1", "B2", "B3", "B4", "SH_DARS")
SCHEME_STYLES = {
    "B1": {"color": "#7F7F7F", "marker": "o", "linestyle": ":", "label": "B1: Blind-RRU + Raw"},
    "B2": {"color": "#0072B2", "marker": "s", "linestyle": "--", "label": "B2: Link-RRU + Mean"},
    "B3": {"color": "#CC79A7", "marker": "^", "linestyle": "-.", "label": "B3: FullMode-DARS"},
    "B4": {"color": "#D55E00", "marker": "D", "linestyle": (0, (4, 1.5, 1, 1.5)), "label": "B4: Hybrid + Mean"},
    "SH_DARS": {"color": "#009E73", "marker": "*", "linestyle": "-", "label": "SH-DARS (Proposed)"},
}

SUITE_SPECS = {
    "freq_selectivity": {
        "filename": "01_freq_selectivity_trends",
        "xlabel": "Frequency-selective fading SD $\\sigma_{\\mathrm{fs}}$ (dB)",
        "xscale": 1.0,
        "title": "Suite 1: Frequency selectivity sweep (simulated data, 95% t-CI)",
    },
    "csi_aging_obss": {
        "filename": "02_csi_aging_obss_trends",
        "xlabel": "Adjacent-SFU 20 MHz subband interference probability (%)",
        "xscale": 100.0,
        "title": "Suite 2: CSI aging & OBSS burst interference sweep (simulated data, 95% t-CI)",
    },
    "psd_edge_ratio": {
        "filename": "03_psd_edge_ratio_trends",
        "xlabel": "6 GHz LPI PSD-limited edge STA ratio (%)",
        "xscale": 100.0,
        "title": "Suite 3: Edge PSD-limited STA ratio sweep (simulated data, 95% t-CI)",
    },
    "scale_pon_load": {
        "filename": "04_scale_pon_load_trends",
        "xlabel": "Associated STAs per SFU ($R_{\\mathrm{PON}} = 2.5$ Gb/s)",
        "xscale": 1.0,
        "title": "Suite 4: Station density & PON contention sweep (simulated data, 95% t-CI)",
    },
}

PANELS_2X2 = (
    ("a   VI P99 E2E delay", "99th-percentile delay (ms)", "vi_p99_ms", 1.0),
    ("b   VI deadline violations", "Violation ratio (%)", "vi_deadline_violation", 100.0),
    ("c   Wireless MPDU retransmissions", "Decode failure ratio (%)", "wireless_retrans_ratio", 100.0),
    ("d   PON pre-grant mismatch", "Mismatch ratio (%)", "pon_pregrant_mismatch", 100.0),
)


def parse_float(val):
    return float(val) if val not in (None, "") else math.nan


def plot_sweep_suite(rows_by_suite, suite_name, seeds):
    spec = SUITE_SPECS[suite_name]
    suite_rows = rows_by_suite[suite_name]
    x_raw_sorted = sorted({parse_float(r["sweep_value"]) for r in suite_rows if r["sweep_value"] != ""})
    x_vals = [v * spec["xscale"] for v in x_raw_sorted]

    indexed = {
        (parse_float(r["sweep_value"]), r["scheme"], r["metric"]): r
        for r in suite_rows
    }

    fig, axes = plt.subplots(2, 2, figsize=(7.1, 4.8), layout="constrained")
    for idx, (panel_title, ylabel, metric, yscale) in enumerate(PANELS_2X2):
        ax = axes[idx // 2][idx % 2]
        for scheme in SCHEMES:
            st = SCHEME_STYLES[scheme]
            xs, ys, y_lo, y_hi = [], [], [], []
            for xr, xp in zip(x_raw_sorted, x_vals):
                rec = indexed.get((xr, scheme, metric))
                if not rec:
                    continue
                m = parse_float(rec["mean"]) * yscale
                if not math.isfinite(m):
                    continue
                lo = max(0.0, parse_float(rec["ci95_low"]) * yscale)
                hi = parse_float(rec["ci95_high"]) * yscale
                xs.append(xp)
                ys.append(m)
                y_lo.append(max(0.0, m - lo) if math.isfinite(lo) else 0.0)
                y_hi.append(max(0.0, hi - m) if math.isfinite(hi) else 0.0)
            if xs:
                ms = 5.5 if scheme == "SH_DARS" else 3.8
                ax.errorbar(
                    xs, ys, yerr=[y_lo, y_hi],
                    color=st["color"], marker=st["marker"], linestyle=st["linestyle"],
                    markersize=ms, capsize=2, elinewidth=0.7, label=st["label"],
                )
        ax.set_title(panel_title, loc="left")
        ax.set_ylabel(ylabel)
        if idx // 2 == 1:
            ax.set_xlabel(spec["xlabel"])
    axes[0][0].legend(fontsize=6.3)
    fig.suptitle(f"{spec['title']} · n={seeds} paired seeds")
    return fig, spec["filename"]


def plot_mode_and_pregrant_breakdown(rows_by_suite, suite_name, seeds):
    suite_rows = rows_by_suite[suite_name]
    spec = SUITE_SPECS[suite_name]
    x_raw_sorted = sorted({parse_float(r["sweep_value"]) for r in suite_rows if r["sweep_value"] != ""})
    labels = [f"{v * spec['xscale']:g}" for v in x_raw_sorted]
    indexed = {(parse_float(r["sweep_value"]), r["scheme"], r["metric"]): r for r in suite_rows}

    fig, (ax_mode, ax_pon) = plt.subplots(1, 2, figsize=(7.1, 2.7), layout="constrained")

    # Left panel: SH-DARS mode evolution stacked bar
    rru_only = [parse_float(indexed.get((x, "SH_DARS", "mode_rru_only_ratio"), {}).get("mean", 0)) * 100 for x in x_raw_sorted]
    hybrid = [parse_float(indexed.get((x, "SH_DARS", "mode_hybrid_ratio"), {}).get("mean", 0)) * 100 for x in x_raw_sorted]
    dru_only = [parse_float(indexed.get((x, "SH_DARS", "mode_dru_only_ratio"), {}).get("mean", 0)) * 100 for x in x_raw_sorted]
    pos = list(range(len(x_raw_sorted)))
    ax_mode.bar(pos, rru_only, width=0.55, color="#0072B2", label="RRU + RRU")
    ax_mode.bar(pos, hybrid, width=0.55, bottom=rru_only, color="#009E73", label="Hybrid (DRU + RRU)")
    bottom2 = [a + b for a, b in zip(rru_only, hybrid)]
    ax_mode.bar(pos, dru_only, width=0.55, bottom=bottom2, color="#D55E00", label="DRU + DRU")
    ax_mode.set_xticks(pos, labels)
    ax_mode.set_xlabel(spec["xlabel"])
    ax_mode.set_ylabel("Active SFU mode share (%)")
    ax_mode.set_ylim(0, 118)
    ax_mode.set_title("a   SH-DARS subblock mode share", loc="left")
    ax_mode.legend(fontsize=6.0, ncol=3, loc="upper center")

    # Right panel: VI Spillover vs Over-grant waste across B1, B4, SH-DARS
    x_vals = [v * spec["xscale"] for v in x_raw_sorted]
    for scheme, metric, suffix, ls in (
        ("B1", "pon_overgrant_waste_ratio", "Over-grant waste", ":"),
        ("B4", "vi_spill_ratio", "VI spillover", "--"),
        ("SH_DARS", "vi_spill_ratio", "VI spillover", "-"),
        ("SH_DARS", "pon_overgrant_waste_ratio", "Over-grant waste", "-."),
    ):
        st = SCHEME_STYLES[scheme]
        ys = [parse_float(indexed.get((xr, scheme, metric), {}).get("mean")) * 100 for xr in x_raw_sorted]
        ax_pon.plot(
            x_vals, ys,
            color=st["color"], marker=st["marker"], linestyle=ls,
            label=f"{scheme} {suffix}",
        )
    ax_pon.set_xlabel(spec["xlabel"])
    ax_pon.set_ylabel("Ratio (%)")
    ax_pon.set_title("b   PON spillover vs slot waste", loc="left")
    ax_pon.legend(fontsize=6.0)

    fig.suptitle(f"Mode adaptation & PON pre-grant trade-off ({suite_name}, simulated, n={seeds})")
    return fig, f"05_{suite_name}_mode_and_pon"


def save_figure(fig, path_stem: Path, emit_svg: bool):
    fig.savefig(path_stem.with_suffix(".png"), dpi=300, facecolor="white")
    if emit_svg:
        fig.savefig(path_stem.with_suffix(".svg"), facecolor="white")
    plt.close(fig)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, default=Path("output/quick_check"),
                        help="Experiment root folder containing csv/summary_ci95_results.csv")
    parser.add_argument("--svg", action="store_true",
                        help="Also export SVG when explicitly requested (default PNG only)")
    args = parser.parse_args()

    csv_dir = args.input / "csv" if (args.input / "csv").exists() else args.input
    summary_file = csv_dir / "summary_ci95_results.csv"
    snapshot_file = csv_dir / "config_snapshot.json"
    fig_dir = args.input / "figure"
    fig_dir.mkdir(parents=True, exist_ok=True)

    snapshot = json.loads(snapshot_file.read_text(encoding="utf-8"))
    seeds = snapshot.get("paired_seeds", 0)

    rows_by_suite = {}
    with summary_file.open(encoding="utf-8", newline="") as f:
        for row in csv.DictReader(f):
            rows_by_suite.setdefault(row["suite"], []).append(row)

    exported = []
    with plt.style.context(STYLE):
        for suite_name in SUITE_SPECS:
            if suite_name in rows_by_suite:
                fig, fname = plot_sweep_suite(rows_by_suite, suite_name, seeds)
                save_figure(fig, fig_dir / fname, args.svg)
                exported.append(f"{fname}.png")
        primary_breakdown = "psd_edge_ratio" if "psd_edge_ratio" in rows_by_suite else next(
            (s for s in SUITE_SPECS if s in rows_by_suite), None
        )
        if primary_breakdown:
            fig, fname = plot_mode_and_pregrant_breakdown(rows_by_suite, primary_breakdown, seeds)
            save_figure(fig, fig_dir / fname, args.svg)
            exported.append(f"{fname}.png")

    manifest = {
        "data_type": "simulated",
        "smoothing": "none (strict raw sample means and paired 95% Student-t CIs)",
        "source_csv": str(summary_file.relative_to(args.input).as_posix()),
        "style_preset": "scripts/assets/publication.mplstyle",
        "formats": ["png", "svg"] if args.svg else ["png"],
        "figures": exported,
    }
    (csv_dir / "figure_manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {len(exported)} PNG figures in {fig_dir}")


if __name__ == "__main__":
    main()
