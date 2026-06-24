package dru.fttr.sim;

import java.util.Random;

public final class ChannelModel {
    private static final double FREQUENCY_CORRELATION = 0.85;

    private final Random random;
    private final SimConfig config;

    public ChannelModel(Random random, SimConfig config) {
        this.random = random;
        this.config = config;
    }

    public double[] normalizedFading(int bins) {
        double[] raw = correlatedGaussian(bins);
        double mean = MathUtil.mean(raw);
        double std = MathUtil.std(raw);
        double[] fading = new double[bins];
        if (config.sigmaFsDb == 0.0 || std == 0.0) {
            return fading;
        }
        for (int i = 0; i < bins; i++) {
            fading[i] = (raw[i] - mean) / std * config.sigmaFsDb;
        }
        return fading;
    }

    public double[] sinrVector(double baseSinrDb) {
        int bins = config.subblockCount * config.binsPerSubblock;
        double[] fading = normalizedFading(bins);
        double[] result = new double[bins];
        for (int i = 0; i < bins; i++) {
            result[i] = baseSinrDb + fading[i];
        }
        return result;
    }

    public CycleSinr generateCycle(SimulationState state) {
        int bins = config.subblockCount * config.binsPerSubblock;
        double[][] commonUnitFadingBySfu = new double[config.sfuCount][];
        for (int sfu = 0; sfu < config.sfuCount; sfu++) {
            commonUnitFadingBySfu[sfu] = normalizedUnitFading(bins);
        }
        double[][] actual = new double[state.allStas().size()][bins];
        double[][] reported = new double[state.allStas().size()][bins];
        double commonShare = MathUtil.clip(config.commonFadingShare, 0.0, 1.0);
        double commonWeight = Math.sqrt(commonShare);
        double privateWeight = Math.sqrt(1.0 - commonShare);
        double errorStd = config.sigmaFsDb == 0.0 ? 0.0 : config.csiErrorStdDb;
        for (Sta sta : state.allStas()) {
            double[] privateUnit = normalizedUnitFading(bins);
            double[] mixed = new double[bins];
            for (int i = 0; i < bins; i++) {
                mixed[i] = commonWeight * commonUnitFadingBySfu[sta.sfuIndex][i] + privateWeight * privateUnit[i];
            }
            double[] actualFading = normalizeAndScale(mixed, config.sigmaFsDb);
            double[] estimationError = normalizeAndScale(normalizedUnitFading(bins), errorStd);
            for (int i = 0; i < bins; i++) {
                actual[sta.id][i] = sta.baseSinrDb + actualFading[i];
                reported[sta.id][i] = actual[sta.id][i] + estimationError[i];
            }
        }
        return new CycleSinr(reported, actual);
    }

    private double[] normalizedUnitFading(int bins) {
        return normalizeAndScale(correlatedGaussian(bins), 1.0);
    }

    private static double[] normalizeAndScale(double[] raw, double scaleDb) {
        double[] result = new double[raw.length];
        double std = MathUtil.std(raw);
        if (scaleDb == 0.0 || std == 0.0) {
            return result;
        }
        double mean = MathUtil.mean(raw);
        for (int i = 0; i < raw.length; i++) {
            result[i] = (raw[i] - mean) / std * scaleDb;
        }
        return result;
    }

    private double[] correlatedGaussian(int bins) {
        double[] values = new double[bins];
        double scale = Math.sqrt(1.0 - FREQUENCY_CORRELATION * FREQUENCY_CORRELATION);
        values[0] = random.nextGaussian();
        for (int i = 1; i < bins; i++) {
            values[i] = FREQUENCY_CORRELATION * values[i - 1] + scale * random.nextGaussian();
        }
        return values;
    }

    public static final class CycleSinr {
        public final double[][] reportedSinrBySta;
        public final double[][] actualSinrBySta;

        CycleSinr(double[][] reportedSinrBySta, double[][] actualSinrBySta) {
            this.reportedSinrBySta = reportedSinrBySta;
            this.actualSinrBySta = actualSinrBySta;
        }
    }
}
