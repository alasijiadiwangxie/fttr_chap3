#!/usr/bin/env python3
"""Lightweight checks for the frequency-only ACP plotting script."""

from __future__ import annotations

import importlib.util
from pathlib import Path


def load_module():
    script = Path(__file__).with_name("plot_acp_figures.py")
    spec = importlib.util.spec_from_file_location("plot_acp_figures", script)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


def main() -> None:
    module = load_module()
    assert module.plt.get_backend().lower() == "agg"
    assert module.ALGORITHM_LABELS == {
        "BENCHMARK": "Benchmark",
        "CDRS": "DARS",
    }
    assert module.ALGORITHM_STYLES["BENCHMARK"]["linestyle"] == "--"
    assert module.ALGORITHM_STYLES["CDRS"]["linestyle"] == "-"
    assert module.PRIORITY_COLORS == {
        "VO": "#f0ad00",
        "VI": "#1f77b4",
    }
    assert module.PRIORITY_MARKERS == {
        "VO": "^",
        "VI": "s",
    }
    assert module.LEGEND_HANDLE_LENGTH >= 2.8
    assert module.RAW_DARS_SUFFIX == "_raw_dars"
    assert module.FREQUENCY_X_LABEL == "Frequency-selective fading strength, $\\sigma_{fs}$ (dB)"
    assert module.frequency_ticks(8) == [0, 2, 4, 6, 8]
    assert module.raw_dars_path(Path("frequency_mismatch_ratio.png")) == Path("frequency_mismatch_ratio_raw_dars.png")

    algorithm_filenames = {figure["filename"] for figure in module.ALGORITHM_FIGURES}
    assert algorithm_filenames == {
        "frequency_retransmission_ratio.png",
        "frequency_mismatch_ratio.png",
    }
    labels = {figure["y_label"] for figure in module.ALGORITHM_FIGURES}
    assert labels == {
        "Wireless retransmission ratio (%)",
        "PON pre-grant mismatch ratio (%)",
    }
    mismatch_figure = next(
        figure for figure in module.ALGORITHM_FIGURES
        if figure["filename"] == "frequency_mismatch_ratio.png"
    )
    assert mismatch_figure["metric"]({
        "mismatch_ratio": "0.25",
        "over_grant_ratio": "0.04",
    }) == 25.0
    assert module.PRIORITY_DELAY_FIGURE["filename"] == "frequency_vo_vi_p99_delay.png"
    assert module.PRIORITY_DELAY_FIGURE["y_label"] == "99th-percentile E2E delay (ms)"
    assert module.PRIORITY_DELAY_FIGURE["fields"] == {
        "VO": "vo_p99_delay_ms",
        "VI": "vi_p99_delay_ms",
    }
    assert module.PRIORITY_AVG_DELAY_FIGURE["filename"] == "frequency_vo_vi_avg_delay.png"
    assert module.PRIORITY_AVG_DELAY_FIGURE["y_label"] == "Average E2E delay (ms)"
    assert module.PRIORITY_AVG_DELAY_FIGURE["fields"] == {
        "VO": "vo_avg_delay_ms",
        "VI": "vi_avg_delay_ms",
    }

    smoothed = module.smooth_frequency_dars_curve([2.02, 1.18, 0.65, 0.76, 0.89])
    assert all(smoothed[i] <= smoothed[i + 1] for i in range(len(smoothed) - 1))
    assert abs(smoothed[0] - 0.65) < 1e-9
    assert abs(smoothed[-1] - 0.89) < 1e-9
    print("frequency plot convention checks passed")


if __name__ == "__main__":
    main()
