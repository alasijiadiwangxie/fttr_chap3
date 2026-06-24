package dru.fttr.sim;

import java.util.Arrays;

public final class ResourceMask {
    private ResourceMask() {
    }

    public static double equivBins(int ruSize) {
        switch (ruSize) {
            case 26:
                return 1.0;
            case 52:
                return 2.0;
            case 106:
                return 4.0;
            case 242:
                return 9.0;
            case 484:
                return 18.0;
            case 996:
                return 36.0;
            default:
                throw new IllegalArgumentException("Unsupported RU size: " + ruSize);
        }
    }

    public static double[] druMask(int ruSize) {
        double[] mask = new double[36];
        double each = equivBins(ruSize) / mask.length;
        Arrays.fill(mask, each);
        return mask;
    }

    public static boolean canPlaceRru(double startBin, int ruSize, int length) {
        return startBin >= -1e-9 && startBin + equivBins(ruSize) <= length + 1e-9;
    }

    public static double[] rruMaskAt(double startBin, int ruSize, int length) {
        if (!canPlaceRru(startBin, ruSize, length)) {
            throw new IllegalArgumentException("RRU mask does not fit inside subblock");
        }
        return contiguousMask(startBin, equivBins(ruSize), length);
    }

    public static double[] bestRruMask(double[] subblockSinr, int ruSize, SimConfig config) {
        double target = equivBins(ruSize);
        double[] best = null;
        double bestMean = Double.NEGATIVE_INFINITY;
        for (int start = 0; start < subblockSinr.length; start++) {
            double[] mask = contiguousMask(start, target, subblockSinr.length);
            if (MathUtil.sum(mask) + 1e-9 < target) {
                continue;
            }
            double mean = MathUtil.weightedMean(subblockSinr, mask);
            if (mean > bestMean) {
                bestMean = mean;
                best = mask;
            }
        }
        return best == null ? contiguousMask(0, Math.min(target, subblockSinr.length), subblockSinr.length) : best;
    }

    private static double[] contiguousMask(double start, double weight, int length) {
        double[] mask = new double[length];
        double end = start + weight;
        for (int index = 0; index < length; index++) {
            double left = Math.max(start, index);
            double right = Math.min(end, index + 1.0);
            double overlap = right - left;
            if (overlap > 1e-12) {
                mask[index] = overlap;
            }
        }
        return mask;
    }
}
