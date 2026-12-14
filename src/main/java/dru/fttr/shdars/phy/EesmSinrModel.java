package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.UlTbPpduTiming;

/** 两种 RU 共用长期选档。RBIR 采用数据音调权重及 LDPC 曲线，旧 EESM/CESM 复现此前的对照。 */
public final class EesmSinrModel {
    public static final double[] BITS_PER_DATA_TONE = UlTbPpduTiming.bitsPerDataTone();
    public static final double[] MCS_THRESHOLD_DB = {
        2.5, 5.5, 8.5, 11.5, 14.8, 18.2, 19.8, 21.5, 24.2, 26.2, 29.0, 31.5
    };
    public static final double[] EESM_BETA = {
        1.0, 1.8, 2.6, 4.5, 7.5, 14.0, 18.5, 25.0, 42.0, 62.0, 110.0, 175.0
    };

    public record CandidateLink(int mcs, int scheduledPackets, double meanPackets, double utilityScore) {}

    private final SimulationConfig.SinrMapping mapping;
    private final double[] scale;
    private final int[] mcs;
    private final int[] packetCapacity;
    private final double[] txEnergyNj;
    private final double[] powers = new double[ObssInterference.GROUPS_PER_20MHZ];
    private final double[] ratios = new double[RuTree80MHz.TONE_GROUPS];

    public EesmSinrModel(SimulationConfig config, Sta[][] rooms) {
        mapping = config.sinrMapping();
        scale = new double[config.totalStations()];
        mcs = new int[scale.length];
        packetCapacity = new int[scale.length];
        txEnergyNj = new double[scale.length];
        int dataTones = RuTree80MHz.RuSize.RU242.dataTones;
        int symbols = UlTbPpduTiming.availableDataSymbols(config);
        for (Sta[] room : rooms) {
            for (Sta sta : room) {
                int i = sta.id();
                scale[i] = LpiPowerControl.toneNoiseRatioScale(config, sta.pathLossDb());
                // 固定每个 STA 的 MCS，选档时不读取当前干扰或译码结果。
                double nominalDb = 10.0 * Math.log10(scale[i]);
                int level = switch (config.mcsRule()) {
                    case TARGET_PER -> LinkPerformance.selectMcs(nominalDb);
                    case FIXED_8 -> 8;
                    case LEGACY -> {
                        int m = MCS_THRESHOLD_DB.length - 1;
                        while (m > 0 && nominalDb - config.mcsMarginDb() < MCS_THRESHOLD_DB[m]) m--;
                        yield m;
                    }
                };
                mcs[i] = level;
                packetCapacity[i] = UlTbPpduTiming.packetCapacity(
                        dataTones, symbols, config.spatialStreams(), level, sta.ac().bits);
                if (packetCapacity[i] < 1) {
                    throw new IllegalArgumentException("RU242 cannot carry one packet at selected MCS for STA " + i);
                }
                double dbm = LpiPowerControl.transmitPowerDbm(config, sta.pathLossDb());
                txEnergyNj[i] = Math.pow(10.0, dbm / 10.0) * UlTbPpduTiming.transmissionUs(config);
            }
        }
    }

    public CandidateLink plan(Sta.QueueState queue) {
        int i = queue.sta.id();
        int count = Math.min(packetCapacity[i], queue.queue.size());
        double expected = count * queue.estimatedSuccessRate();
        return new CandidateLink(mcs[i], count, expected, expected * queue.sta.ac().bits);
    }

    public int mcs(Sta sta) { return mcs[sta.id()]; }
    public int capacityPackets(Sta sta) { return packetCapacity[sta.id()]; }
    double scale(Sta sta) { return scale[sta.id()]; }
    public double nominalDb(Sta sta) { return 10 * Math.log10(scale[sta.id()]); }

    public double txEnergyNj(Sta sta) {
        return txEnergyNj[sta.id()];
    }

    public double actualMpduSuccessProbability(Sta sta, RuTree80MHz.RuNode node, int subblock,
                                                double[] actualGains, ObssInterference obss) {
        int offset = subblock * RuTree80MHz.TONE_GROUPS;
        if (node.size() != RuTree80MHz.RuSize.RU242) {
            throw new IllegalArgumentException("controlled comparison requires RU242");
        }
        if (mapping == SimulationConfig.SinrMapping.RBIR) {
            var plan = Ru242TonePlan.of(node);
            for (int k = 0; k < plan.groupCount(); k++) {
                int g = plan.group(k);
                ratios[g] = scale[sta.id()] * actualGains[offset + g] * obss.attenuationAt(sta.sfuId(), offset + g);
            }
            int level = mcs[sta.id()];
            double db = LinkPerformance.effectiveDb(mapping, level, plan, ratios);
            return LinkPerformance.success(level, db, sta.ac().bits);
        }
        double min = Double.POSITIVE_INFINITY;
        for (int k = 0; k < powers.length; k++) {
            int g = offset + node.groups()[k];
            powers[k] = scale[sta.id()] * actualGains[g] * obss.attenuationAt(sta.sfuId(), g);
            min = Math.min(min, powers[k]);
        }
        int level = mcs[sta.id()];
        double sum = 0;
        double effective;
        if (mapping == SimulationConfig.SinrMapping.CESM) {
            // 容量等效映射仅用于敏感性检验，保持每组平均 log(1 + SINR)。
            for (double power : powers) sum += Math.log1p(power);
            effective = Math.expm1(sum / powers.length);
        } else {
            // 移出最小项，避免高信噪比下所有指数项同时下溢。
            double beta = EESM_BETA[level];
            for (double power : powers) sum += Math.exp((min - power) / beta);
            effective = min - beta * Math.log(sum / powers.length);
        }
        return ArrivalMomentsTable.logisticSuccess(10.0 * Math.log10(effective) - MCS_THRESHOLD_DB[level]);
    }
}
