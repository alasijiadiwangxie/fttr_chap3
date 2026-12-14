package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * 频域相关、时间 AR(1) 演化的衰落模型。零均值针对 dB 域，线性增益的中位数为 1。
 */
public final class ChannelTruth {
    private static final double LN10_OVER_10 = Math.log(10.0) / 10.0;

    private final SimulationConfig config;
    private final SplittableRandom rng;
    private final double[][][] historyDb;
    private final double[][] currentLinearGain;
    private final double alphaTime;
    private final double timeInnovationScale;
    private final double freqIndependentScale;

    public ChannelTruth(SimulationConfig config, long seed) {
        this(config, seed, 0);
    }

    // 延迟历史仅供独立的 CSI 参考模型使用。
    public ChannelTruth(SimulationConfig config, long seed, int delayCycles) {
        if (delayCycles < 0) {
            throw new IllegalArgumentException("delayCycles must be non-negative");
        }
        this.config = config;
        this.rng = CrnStream.stream(seed, CrnStream.DOMAIN_CHANNEL, 0);
        int ringSize = Math.addExact(delayCycles, 1);
        int staCount = config.totalStations();
        int totalGroups = config.totalToneGroups();
        this.historyDb = new double[ringSize][staCount][totalGroups];
        this.currentLinearGain = new double[staCount][totalGroups];
        if (config.sigmaFsDb() == 0.0) {
            for (double[] gains : currentLinearGain) {
                Arrays.fill(gains, 1.0);
            }
        }
        double dtMs = config.wifiCycleUs() / 1000.0;
        this.alphaTime = Math.exp(-dtMs / config.coherenceTimeMs());
        this.timeInnovationScale = Math.sqrt(Math.max(0.0, 1.0 - alphaTime * alphaTime));
        double rho = config.freqCorrelation();
        this.freqIndependentScale = Math.sqrt(Math.max(0.0, 1.0 - rho * rho));
    }

    public void advanceToCycle(int cycle) {
        double sigma = config.sigmaFsDb();
        if (sigma == 0.0) {
            return;
        }
        int ring = historyDb.length;
        double[][] currentDb = historyDb[cycle % ring];
        double[][] prevDb = historyDb[(cycle + ring - 1) % ring];
        int groups = config.toneGroupsPerSubblock();
        double rho = config.freqCorrelation();

        for (int sta = 0; sta < currentDb.length; sta++) {
            for (int block = 0; block < config.subblockCount(); block++) {
                int start = block * groups;
                double innovation = 0.0;
                for (int k = start; k < start + groups; k++) {
                    double g = rng.nextGaussian();
                    innovation = (k == start) ? g : (rho * innovation + freqIndependentScale * g);
                    double db = (cycle == 0)
                            ? sigma * innovation
                            : (alphaTime * prevDb[sta][k] + sigma * timeInnovationScale * innovation);
                    currentDb[sta][k] = db;
                    currentLinearGain[sta][k] = Math.exp(db * LN10_OVER_10);
                }
            }
        }
    }

    public double[][] staleFadingDb(int cycle) {
        int age = effectiveAgeCycles(cycle);
        int ring = historyDb.length;
        return historyDb[(cycle - age + ring) % ring];
    }

    public int effectiveAgeCycles(int cycle) {
        return Math.min(cycle, historyDb.length - 1);
    }

    public double alphaTime() {
        return alphaTime;
    }

    public double[][] actualLinearGain() {
        return currentLinearGain;
    }
}
