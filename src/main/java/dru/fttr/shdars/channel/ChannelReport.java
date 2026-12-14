package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * 逐频率组以一次带噪观测估计 dB 域衰落。调度时只使用已经完成的上一批观测。
 */
public final class ChannelReport {
    private static final double LN10_OVER_10 = Math.log(10.0) / 10.0;

    private final double signalVariance;
    private final int stationsPerRoom;
    private final boolean persistentInterference;
    private final double noiseStd;
    private final SplittableRandom noiseRng;
    private final double[][] reportedGain;
    private double conditionalVariance;

    public ChannelReport(SimulationConfig config, long seed) {
        this(config, seed, 0.0);
    }

    public ChannelReport(SimulationConfig config, long seed, double noiseStdDb) {
        if (!Double.isFinite(noiseStdDb) || noiseStdDb < 0.0) {
            throw new IllegalArgumentException("noiseStdDb must be finite and non-negative");
        }
        this.signalVariance = config.sigmaFsDb() * config.sigmaFsDb();
        this.stationsPerRoom = config.stasPerSfu();
        this.persistentInterference = config.obssMask() >= 0;
        this.noiseStd = noiseStdDb;
        this.noiseRng = CrnStream.stream(seed, CrnStream.DOMAIN_CSI_NOISE, 0);
        this.reportedGain = new double[config.totalStations()][config.totalToneGroups()];
        this.conditionalVariance = signalVariance;
        for (double[] row : reportedGain) {
            Arrays.fill(row, 1.0);
        }
    }

    public void observeCycle(int cycle, ChannelTruth truth) {
        if (signalVariance == 0.0) {
            return;
        }
        double[][] staleDb = truth.staleFadingDb(cycle);
        int age = truth.effectiveAgeCycles(cycle);
        double corr = Math.pow(truth.alphaTime(), age);
        double noiseVar = noiseStd * noiseStd;
        double mmseGain = corr * signalVariance / (signalVariance + noiseVar);
        conditionalVariance = Math.max(0.0, signalVariance * (1.0 - corr * mmseGain));

        for (int sta = 0; sta < reportedGain.length; sta++) {
            for (int k = 0; k < reportedGain[sta].length; k++) {
                double noisyObsDb = staleDb[sta][k] + noiseStd * noiseRng.nextGaussian();
                double posteriorMeanDb = mmseGain * noisyObsDb;
                // 将 dB 域估计值转回线性域，得到条件中位数。
                reportedGain[sta][k] = Math.exp(posteriorMeanDb * LN10_OVER_10);
            }
        }
    }

    public double[][] reportedLinearGain() {
        return reportedGain;
    }

    /** 在本轮信道推进之前调用。首轮无历史，使用长期预算。固定干扰也只从上轮观测中获知。 */
    public void observePrevious(int cycle, ChannelTruth truth, ObssInterference previous) {
        if (cycle == 0 || (signalVariance == 0 && (cycle > 1 || !persistentInterference))) return;
        double[][] last = truth.staleFadingDb(cycle - 1);
        double alpha = truth.alphaTime();
        double gain = signalVariance == 0 ? 0 : alpha * signalVariance / (signalVariance + noiseStd * noiseStd);
        conditionalVariance = signalVariance * (1 - gain * alpha);
        for (int i = 0; i < reportedGain.length; i++) {
            int sfu = i / stationsPerRoom;
            for (int g = 0; g < reportedGain[i].length; g++) {
                double db = last[i][g] + (noiseStd == 0 ? 0 : noiseStd * noiseRng.nextGaussian());
                double fading = Math.exp(db * gain * LN10_OVER_10);
                // 独立重抽的干扰不可由上一周期命中位置预测。
                reportedGain[i][g] = persistentInterference ? fading * previous.attenuationAt(sfu, g) : fading;
            }
        }
    }

    public double conditionalVarianceDb2() {
        return conditionalVariance;
    }
}
