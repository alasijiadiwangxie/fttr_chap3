package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.SplittableRandom;

/**
 * MFU 侧获取的带反馈延迟与测量噪声的上报 CSI 及无偏 MMSE 后验均值估计。
 */
public final class ChannelReport {
    private static final double LN10_OVER_10 = Math.log(10.0) / 10.0;

    private final SimulationConfig config;
    private final SplittableRandom noiseRng;
    private final double[][] posteriorMeanLinearGain;
    private final double steadyConditionalVarDb2;

    public ChannelReport(SimulationConfig config, long seed) {
        this.config = config;
        this.noiseRng = CrnStream.stream(seed, CrnStream.DOMAIN_CSI_NOISE, 0);
        this.posteriorMeanLinearGain = new double[config.totalStations()][config.totalToneGroups()];
        double sigVar = config.sigmaFsDb() * config.sigmaFsDb();
        double noiseVar = config.csiNoiseStdDb() * config.csiNoiseStdDb();
        if (sigVar == 0.0) {
            this.steadyConditionalVarDb2 = 0.0;
        } else {
            double dtMs = config.wifiCycleUs() / 1000.0;
            double corr = Math.exp(-config.csiDelayCycles() * dtMs / Math.max(0.1, config.coherenceTimeMs()));
            double mmseGain = corr * sigVar / (sigVar + noiseVar);
            this.steadyConditionalVarDb2 = Math.max(0.0, sigVar * (1.0 - corr * mmseGain));
        }
    }

    public void observeCycle(int cycle, ChannelTruth truth) {
        double sigma = config.sigmaFsDb();
        double noiseStd = config.csiNoiseStdDb();
        int totalGroups = config.totalToneGroups();
        if (sigma == 0.0) {
            for (double[] row : posteriorMeanLinearGain) {
                java.util.Arrays.fill(row, 1.0);
            }
            return;
        }
        double[][] staleDb = truth.staleFadingDb(cycle);
        int age = truth.effectiveAgeCycles(cycle);
        double corr = Math.pow(truth.alphaTime(), age);
        double sigVar = sigma * sigma;
        double noiseVar = noiseStd * noiseStd;
        double mmseGain = corr * sigVar / (sigVar + noiseVar);

        for (int sta = 0; sta < posteriorMeanLinearGain.length; sta++) {
            for (int k = 0; k < totalGroups; k++) {
                double noisyObsDb = staleDb[sta][k] + noiseStd * noiseRng.nextGaussian();
                double posteriorMeanDb = mmseGain * noisyObsDb;
                // Keep exact posterior mean in dB domain; intra-RU spatial residual roughness
                // is accounted for in EesmSinrModel so reported & actual SINR remain unbiased.
                posteriorMeanLinearGain[sta][k] = Math.exp(posteriorMeanDb * LN10_OVER_10);
            }
        }
    }

    public double[][] reportedLinearGain() {
        return posteriorMeanLinearGain;
    }

    public double conditionalVarianceDb2() {
        return steadyConditionalVarDb2;
    }
}
