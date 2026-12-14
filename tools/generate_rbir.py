"""Generate equiprobable finite-constellation mutual information in bit/symbol."""

import csv
import math
from pathlib import Path

import numpy as np
from numpy.polynomial.hermite import hermgauss

OUTPUT = Path(__file__).resolve().parents[1] / "src/main/resources/phy/rbir.csv"
SNR_DB = np.arange(-200, 451) / 10
CONSTELLATIONS = (2, 4, 16, 64, 256, 1024)


def information(snr_db, size, order):
    """I(X; sqrt(SNR) X + Z) for unit-energy symbols and Z ~ CN(0, 1)."""
    axes = 1 if size == 2 else 2
    length = 2 if size == 2 else math.isqrt(size)
    levels = (2 * np.arange(length) + 1 - length) / math.sqrt(axes * (length**2 - 1) / 3)
    # An equiprobable PAM alphabet is symmetric about zero. Evaluate one half of
    # the transmitted points against the full alphabet of possible decisions.
    delta = levels[:length // 2, None, None] - levels[None, :, None]
    z, w = hermgauss(order)
    w /= math.sqrt(math.pi)  # Real noise variance 1/2 on each axis.
    result = np.empty(len(snr_db))
    for i, scale in enumerate(10 ** (np.asarray(snr_db) / 20)):
        d = scale * delta
        log_ratio = np.logaddexp.reduce(-d * (d + 2 * z), axis=1)
        result[i] = math.log2(size) - axes * np.mean(log_ratio @ w) / math.log(2)
    return result


def checked_column(size):
    values = information(SNR_DB, size, 256)
    reference = information(SNR_DB, size, 128)
    error = np.max(np.abs(values - reference))
    if not np.all(np.isfinite(values)) or not error < 1e-6:
        raise ValueError(f"Quadrature failed for M={size}, error={error}")
    if np.any(np.diff(values) < 0) or np.any(values > math.log2(size)):
        raise ValueError(f"Nonmonotone or out-of-range MI for M={size}")
    if np.any(values > np.log2(1 + 10 ** (SNR_DB / 10)) + 1e-13):
        raise ValueError(f"MI above complex Gaussian capacity for M={size}")
    if not (0 < values[0] <= math.log2(1.01) and math.log2(size) - values[-1] < 1e-10):
        raise ValueError(f"Unexpected low- or high-SNR limit for M={size}")
    print(f"M={size:4d}  max |I256-I128|={error:.3g} bit/symbol")
    return values


def check_example(values):
    # Compare grid lookup and direct quadrature at the original MCS 9 test point.
    low, high = 28.223646, 34.223646
    target = np.dot([0.25, 0.75], information([low, high], 256, 256))
    interpolated = np.dot([0.25, 0.75], np.interp([low, high], SNR_DB, values))
    lookup = np.interp(interpolated, values, SNR_DB)
    for _ in range(32):
        mid = (low + high) / 2
        if information([mid], 256, 192)[0] < target:
            low = mid
        else:
            high = mid
    if abs(mid - 29.46) > 0.005 or abs(lookup - mid) > 0.005:
        raise ValueError(f"256-QAM partial interference: grid {lookup}, direct {mid}")
    print(f"256-QAM 25% hit: direct {mid:.6f} dB, grid {lookup:.6f} dB")


def main():
    columns = [checked_column(size) for size in CONSTELLATIONS]
    check_example(columns[4])
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with OUTPUT.open("w", newline="", encoding="ascii") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(("snr_db", "bpsk", "qpsk", "qam16", "qam64", "qam256", "qam1024"))
        writer.writerows(zip(SNR_DB, *columns, strict=True))


if __name__ == "__main__":
    main()
