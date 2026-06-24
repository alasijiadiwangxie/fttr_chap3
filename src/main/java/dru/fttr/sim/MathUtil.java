package dru.fttr.sim;

public final class MathUtil {
    private MathUtil() {
    }

    public static double sum(double[] values) {
        double result = 0.0;
        for (double value : values) {
            result += value;
        }
        return result;
    }

    public static double mean(double[] values) {
        if (values.length == 0) {
            return 0.0;
        }
        return sum(values) / values.length;
    }

    public static double std(double[] values) {
        if (values.length == 0) {
            return 0.0;
        }
        double mean = mean(values);
        double sumSq = 0.0;
        for (double value : values) {
            double diff = value - mean;
            sumSq += diff * diff;
        }
        return Math.sqrt(sumSq / values.length);
    }

    public static double weightedMean(double[] values, double[] weights) {
        double numerator = 0.0;
        double denominator = 0.0;
        for (int i = 0; i < values.length; i++) {
            numerator += values[i] * weights[i];
            denominator += weights[i];
        }
        return denominator == 0.0 ? 0.0 : numerator / denominator;
    }

    public static double weightedStd(double[] values, double[] weights) {
        double mean = weightedMean(values, weights);
        double numerator = 0.0;
        double denominator = 0.0;
        for (int i = 0; i < values.length; i++) {
            double diff = values[i] - mean;
            numerator += weights[i] * diff * diff;
            denominator += weights[i];
        }
        return denominator == 0.0 ? 0.0 : Math.sqrt(numerator / denominator);
    }

    public static double clip(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
