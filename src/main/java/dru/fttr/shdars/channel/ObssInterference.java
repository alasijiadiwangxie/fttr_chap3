package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * 邻区房间 SFU / OBSS 在 20 MHz 子信道粒度上的随机突发同频干扰模型（可配置开关）。
 * 每个 80 MHz 子块包含 4 个 20 MHz 段（每段 36 个精细子带组）。
 */
public final class ObssInterference {
    public static final int GROUPS_PER_20MHZ = 36;
    private static final double LN10_OVER_10 = Math.log(10.0) / 10.0;

    private final SimulationConfig config;
    private final SplittableRandom rng;
    private final double[][] segmentAttenuationLinear;
    private final double meanDropPerSegmentDb;
    private final double varDropPerSegmentDb2;

    public ObssInterference(SimulationConfig config, long seed) {
        this.config = config;
        this.rng = CrnStream.stream(seed, CrnStream.DOMAIN_OBSS, 0);
        int total20MhzSegments = config.subblockCount() * 4;
        this.segmentAttenuationLinear = new double[config.sfuCount()][total20MhzSegments];
        for (double[] row : segmentAttenuationLinear) {
            Arrays.fill(row, 1.0);
        }
        double p = config.obssInterferenceProb();
        if (p <= 0.0) {
            this.meanDropPerSegmentDb = 0.0;
            this.varDropPerSegmentDb2 = 0.0;
        } else {
            double a = config.obssInterferenceMinDb();
            double b = config.obssInterferenceMaxDb();
            double meanHit = 0.5 * (a + b);
            double secondMomentHit = (a * a + a * b + b * b) / 3.0;
            this.meanDropPerSegmentDb = p * meanHit;
            this.varDropPerSegmentDb2 = Math.max(0.0, p * secondMomentHit - meanDropPerSegmentDb * meanDropPerSegmentDb);
        }
    }

    public void advanceToCycle(int cycle) {
        double p = config.obssInterferenceProb();
        for (int sfu = 0; sfu < segmentAttenuationLinear.length; sfu++) {
            double[] segs = segmentAttenuationLinear[sfu];
            if (p <= 0.0) {
                Arrays.fill(segs, 1.0);
                continue;
            }
            for (int seg = 0; seg < segs.length; seg++) {
                if (rng.nextDouble() < p) {
                    double dropDb = rng.nextDouble(
                            config.obssInterferenceMinDb(),
                            config.obssInterferenceMaxDb());
                    segs[seg] = Math.exp(-dropDb * LN10_OVER_10);
                } else {
                    segs[seg] = 1.0;
                }
            }
        }
    }

    public double attenuationAt(int sfuId, int globalToneGroup) {
        return segmentAttenuationLinear[sfuId][globalToneGroup / GROUPS_PER_20MHZ];
    }

    public double expectedSinrDropDb(int coveredSegments20Mhz) {
        if (meanDropPerSegmentDb == 0.0) {
            return 0.0;
        }
        // Under concave EESM, multi-segment spreading slightly amplifies multi-segment hit penalty by ~1.12x
        double concavityFactor = coveredSegments20Mhz > 1 ? 1.12 : 1.0;
        return meanDropPerSegmentDb * concavityFactor;
    }

    public double sinrDropVarianceDb2(int coveredSegments20Mhz) {
        if (varDropPerSegmentDb2 == 0.0) {
            return 0.0;
        }
        return varDropPerSegmentDb2 / Math.max(1, coveredSegments20Mhz);
    }
}
