package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * 固定频段干扰或每周期、每个 SFU 的各 20 MHz 段独立命中 OBSS 干扰。
 * 命中时，段内所有频率组的线性 SINR 同乘一个固定衰减系数。
 */
public final class ObssInterference {
    public static final int GROUPS_PER_20MHZ = 36;
    private final long seed;
    private final double probability;
    private final double hitAttenuation;
    private final int fixedMask;
    private final double[][] segmentAttenuationLinear;

    public ObssInterference(SimulationConfig config, long seed) {
        this.seed = seed;
        this.probability = config.obssInterferenceProb();
        this.fixedMask = config.obssMask();
        this.hitAttenuation = Math.pow(10.0, -config.obssDropDb() / 10.0);
        int total20MhzSegments = config.totalToneGroups() / GROUPS_PER_20MHZ;
        this.segmentAttenuationLinear = new double[config.sfuCount()][total20MhzSegments];
        for (double[] row : segmentAttenuationLinear) {
            Arrays.fill(row, 1.0);
            if (fixedMask >= 0) {
                for (int i = 0; i < row.length; i++) {
                    if ((fixedMask & (1 << i)) != 0) row[i] = hitAttenuation;
                }
            }
        }
    }

    public void advanceToCycle(int cycle) {
        if (fixedMask >= 0) return;
        // 不同概率点共享同一组均匀数，改变 p 不会改变后续段的抽样位置。
        SplittableRandom rng = CrnStream.stream(seed, CrnStream.DOMAIN_OBSS, cycle);
        for (double[] segs : segmentAttenuationLinear) {
            for (int seg = 0; seg < segs.length; seg++) {
                segs[seg] = rng.nextDouble() < probability ? hitAttenuation : 1.0;
            }
        }
    }

    public double attenuationAt(int sfuId, int globalToneGroup) {
        return segmentAttenuationLinear[sfuId][globalToneGroup / GROUPS_PER_20MHZ];
    }
}
