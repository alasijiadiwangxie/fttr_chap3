package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Sta;

import java.util.HashMap;
import java.util.Map;

/**
 * 统一指数有效 SINR 映射（EESM）与 IEEE 802.11be/bn MCS 0-11 链路抽象评估器。
 * RRU 与 DRU 完全共用同一套 EESM 系数与译码曲线，并精确补偿 MMSE 块内空间残差凹函数损耗，实现统计无偏预测。
 */
public final class EesmSinrModel {
    public static final double[] BITS_PER_DATA_TONE = {
        0.5, 1.0, 1.5, 2.0, 3.0, 4.0, 4.5, 5.0, 6.0, 20.0 / 3.0, 7.5, 25.0 / 3.0
    };
    public static final double[] MCS_THRESHOLD_DB = {
        2.5, 5.5, 8.5, 11.5, 14.8, 18.2, 19.8, 21.5, 24.2, 26.2, 29.0, 31.5
    };
    public static final double[] EESM_BETA = {
        1.0, 1.8, 2.6, 4.5, 7.5, 14.0, 18.5, 25.0, 42.0, 62.0, 110.0, 175.0
    };

    private static final double DB_PER_NEPER = 10.0 / Math.log(10.0);
    private static final double LN10_OVER_10 = Math.log(10.0) / 10.0;
    private static final double[] GH_X = {-2.85697001, -1.35562618, 0.0, 1.35562618, 2.85697001};
    private static final double[] GH_W = {0.01125741, 0.22207592, 0.53333333, 0.22207592, 0.01125741};

    private static final double[] EXP_LUT = new double[8193];
    private static final double EXP_STEP = 1.0 / 128.0;

    static {
        for (int i = 0; i < EXP_LUT.length; i++) {
            EXP_LUT[i] = Math.exp(-i * EXP_STEP);
        }
    }

    public record CandidateLink(
            int mcs,
            int scheduledPackets,
            double meanPackets,
            double packetVariance,
            double meanSuccessProb,
            double utilityScore) {}

    private static final class CachedNodeSinr {
        final double[] marginDb = new double[MCS_THRESHOLD_DB.length];
        int cycle = -1;
        int computedMcsMask;
        double avgSinrDb;
        double minScaledPower;
        boolean nearlyFlat;
    }

    private final SimulationConfig config;
    private final double[][] rruScaleByStaSize;
    private final double[][] druScaleByStaSize;
    private final ArrivalMomentsTable[][] momentsTables;
    private final double[][] blockUncertaintyStdDb;
    private final double[][][] intraRoughnessPenaltyDb;
    private final CachedNodeSinr[][] sinrCache;
    private final int nodesPerBlock;
    private final int rruNodeCount;
    private int currentCycle = -1;

    public EesmSinrModel(
            SimulationConfig config,
            Sta[][] rooms,
            ChannelReport channelReport,
            ObssInterference obss) {
        this.config = config;
        int totalStas = config.totalStations();
        int sizeCount = RuTree80MHz.RuSize.values().length;
        this.rruScaleByStaSize = new double[totalStas][sizeCount];
        this.druScaleByStaSize = new double[totalStas][sizeCount];
        for (Sta[] room : rooms) {
            for (Sta sta : room) {
                for (RuTree80MHz.RuSize sz : RuTree80MHz.RuSize.values()) {
                    rruScaleByStaSize[sta.id()][sz.ordinal()] = LpiPowerControl.toneNoiseRatioScale(
                            config, sta.pathLossDb(), sz, RuTree80MHz.RuMode.RRU);
                    if (sz.druPsdWidthMhz > 0.0) {
                        druScaleByStaSize[sta.id()][sz.ordinal()] = LpiPowerControl.toneNoiseRatioScale(
                                config, sta.pathLossDb(), sz, RuTree80MHz.RuMode.DRU);
                    }
                }
            }
        }

        this.rruNodeCount = RuTree80MHz.RRU_TREE.nodes.size();
        this.nodesPerBlock = rruNodeCount + RuTree80MHz.DRU_TREE.nodes.size();
        this.sinrCache = new CachedNodeSinr[totalStas][config.subblockCount() * nodesPerBlock];

        this.momentsTables = new ArrivalMomentsTable[2][];
        this.blockUncertaintyStdDb = new double[2][];
        this.intraRoughnessPenaltyDb = new double[2][][];
        Map<Long, ArrivalMomentsTable> sharedTables = new HashMap<>();

        double condVar = channelReport.conditionalVarianceDb2();
        for (RuTree80MHz.RuMode mode : RuTree80MHz.RuMode.values()) {
            RuTree80MHz tree = RuTree80MHz.of(mode);
            int nNodes = tree.nodes.size();
            momentsTables[mode.ordinal()] = new ArrivalMomentsTable[nNodes];
            blockUncertaintyStdDb[mode.ordinal()] = new double[nNodes];
            intraRoughnessPenaltyDb[mode.ordinal()] = new double[nNodes][MCS_THRESHOLD_DB.length];

            for (RuTree80MHz.RuNode node : tree.nodes) {
                double nInd = Math.max(1.0, node.independentGroupCount(config.freqCorrelation()));
                double blockCsiVar = condVar / nInd;
                double obssVar = obss.sinrDropVarianceDb2(node.coveredSegments20Mhz());
                double totalBlockStd = Math.sqrt(blockCsiVar + obssVar);
                long bucket = Math.round(1000.0 * totalBlockStd);
                double quantizedStd = bucket / 1000.0;
                momentsTables[mode.ordinal()][node.id()] = sharedTables.computeIfAbsent(
                        bucket, ignored -> new ArrivalMomentsTable(quantizedStd));
                blockUncertaintyStdDb[mode.ordinal()][node.id()] = quantizedStd;

                double intraStd = Math.sqrt(Math.max(0.0, condVar * (1.0 - 1.0 / nInd)));
                double obssMeanDrop = obss.expectedSinrDropDb(node.coveredSegments20Mhz());
                for (int mcs = 0; mcs < MCS_THRESHOLD_DB.length; mcs++) {
                    intraRoughnessPenaltyDb[mode.ordinal()][node.id()][mcs] =
                            computeIntraRoughnessPenaltyDb(intraStd, mcs) + obssMeanDrop;
                }
            }
        }
    }

    public void beginCycle(int cycle) {
        this.currentCycle = cycle;
    }

    /**
     * 频选与失配感知的候选链路评估（用于 B2, B3, B4, SH_DARS）。
     * 当所有高阶 MCS 均低于保守门限时，自动回退至最稳健的 MCS 0 保底传输，彻底消除边缘终端饥饿死锁。
     */
    public CandidateLink evaluateLinkAware(
            Sta sta,
            RuTree80MHz.RuNode node,
            int subblock,
            int ofdmSymbols,
            double[] reportedStaGains,
            int schedulablePackets,
            double urgencyWeight,
            boolean enableRiskPenalty,
            double opticalBackpressureFactor) {
        if (schedulablePackets <= 0 || node.size() == null) {
            return null;
        }
        AccessCategory ac = sta.ac();
        double scale = baseScale(sta.id(), node);
        if (scale <= 0.0) {
            return null;
        }
        int blockOffset = subblock * config.toneGroupsPerSubblock();
        CachedNodeSinr cached = getOrInitNodeCache(sta.id(), node, subblock, reportedStaGains, scale, blockOffset);

        int modeIdx = node.mode().ordinal();
        ArrivalMomentsTable table = momentsTables[modeIdx][node.id()];
        double uncertaintyStd = blockUncertaintyStdDb[modeIdx][node.id()];
        double requiredMarginDb = ArrivalMomentsTable.LDPC_SLOPE_DB
                * Math.log(ac.minSuccess / (1.0 - ac.minSuccess))
                + ac.safetyZeta * uncertaintyStd;

        int chosenMcs = -1;
        int chosenPackets = 0;
        double chosenMargin = 0.0;
        double chosenMeanPackets = -1.0;

        if (!config.enableDynamicMcs()) {
            int fixed = config.fixedMcsIndex();
            int cap = packetCapacity(node.size(), ofdmSymbols, ac, fixed);
            int pkts = Math.min(schedulablePackets, cap);
            if (pkts <= 0) {
                return null;
            }
            double margin = computeMarginDb(cached, node, reportedStaGains, blockOffset, scale, fixed);
            chosenMcs = fixed;
            chosenPackets = pkts;
            chosenMargin = margin;
            chosenMeanPackets = pkts * table.meanProbability(margin);
        } else {
            for (int mcs = MCS_THRESHOLD_DB.length - 1; mcs >= 0; mcs--) {
                if (mcs > 0 && cached.avgSinrDb < MCS_THRESHOLD_DB[mcs] + requiredMarginDb) {
                    continue;
                }
                int cap = packetCapacity(node.size(), ofdmSymbols, ac, mcs);
                int pkts = Math.min(schedulablePackets, cap);
                if (pkts <= 0) {
                    if (mcs == 0) {
                        return null;
                    }
                    continue;
                }
                double margin = computeMarginDb(cached, node, reportedStaGains, blockOffset, scale, mcs);
                boolean meetsTarget = (margin >= requiredMarginDb) || (mcs == 0 && chosenMcs < 0);
                if (meetsTarget) {
                    double meanPkts = pkts * table.meanProbability(margin);
                    if (meanPkts > chosenMeanPackets) {
                        chosenMcs = mcs;
                        chosenPackets = pkts;
                        chosenMargin = margin;
                        chosenMeanPackets = meanPkts;
                    }
                }
            }
        }
        if (chosenMcs < 0 || chosenPackets <= 0) {
            return null;
        }
        ArrivalMomentsTable.DecodeMoments moments = table.lookupMoments(chosenMargin);
        double meanProb = moments.meanProb();
        double pktMean = chosenPackets * meanProb;
        double pktVar = ArrivalMomentsTable.totalPacketVariance(chosenPackets, moments);

        double expectedBits = pktMean * ac.bits;
        double scheduledBits = (double) chosenPackets * ac.bits;
        double riskPenaltyBits = enableRiskPenalty
                ? config.riskPenaltyScale() * ac.riskLambda * ac.weight * scheduledBits * (1.0 - meanProb)
                : 0.0;
        double backpressureBits = opticalBackpressureFactor * expectedBits;
        double rawScore = Math.max(1e-6, urgencyWeight * expectedBits - riskPenaltyBits - backpressureBits);
        // Infinitesimal spectrum-parsimony tie-breaker: when two RU sizes deliver identical expected bits & risk,
        // prefer the smaller RU so large RUs remain free for bulk-queue stations.
        double score = rawScore * (1.0 - 1e-6 * node.groups().length);

        return new CandidateLink(chosenMcs, chosenPackets, pktMean, pktVar, meanProb, score);
    }

    /**
     * 盲信道连续 RRU 评估（用于传统 Cd-CRS 基线 B1：仅依据宽带路径损耗平均信噪比选 MCS，不感知子带频选深衰落）。
     */
    public CandidateLink evaluateBlindWidebandRru(
            Sta sta,
            RuTree80MHz.RuNode node,
            int ofdmSymbols,
            int schedulablePackets,
            double urgencyWeight) {
        if (schedulablePackets <= 0 || node.size() == null) {
            return null;
        }
        AccessCategory ac = sta.ac();
        double scale = baseScale(sta.id(), node);
        if (scale <= 0.0) {
            return null;
        }
        double nominalSinrDb = DB_PER_NEPER * Math.log(scale);
        int chosenMcs = 0;
        if (!config.enableDynamicMcs()) {
            chosenMcs = config.fixedMcsIndex();
        } else {
            // Wideband blind rate control (Minstrel-like): knows average pathloss & wideband fading spread,
            // but is blind to specific subband fading notches and sudden OBSS bursts.
            double widebandBackoffDb = 0.65 * config.sigmaFsDb()
                    + ArrivalMomentsTable.LDPC_SLOPE_DB * Math.log(0.90 / 0.10);
            for (int mcs = MCS_THRESHOLD_DB.length - 1; mcs >= 0; mcs--) {
                if (nominalSinrDb - MCS_THRESHOLD_DB[mcs] >= widebandBackoffDb || mcs == 0) {
                    chosenMcs = mcs;
                    break;
                }
            }
        }
        int pkts = Math.min(schedulablePackets, packetCapacity(node.size(), ofdmSymbols, ac, chosenMcs));
        if (pkts <= 0) {
            return null;
        }
        // B1 assumes theoretical scheduled capacity arrives without fading loss
        double score = urgencyWeight * pkts * ac.bits;
        return new CandidateLink(chosenMcs, pkts, pkts, 0.0, 1.0, score);
    }

    /**
     * 基于真实多径衰落与当周期邻区突发干扰计算单 MPDU 实际译码成功概率。
     */
    public double actualMpduSuccessProbability(
            Sta sta,
            RuTree80MHz.RuNode node,
            int subblock,
            int mcs,
            double[] actualStaGains,
            ObssInterference obss) {
        double scale = baseScale(sta.id(), node);
        int offset = subblock * config.toneGroupsPerSubblock();
        double minPower = Double.POSITIVE_INFINITY;
        double sumPower = 0.0;
        int[] groups = node.groups();
        double[] effectivePowers = new double[groups.length];
        for (int i = 0; i < groups.length; i++) {
            int globalGroup = offset + groups[i];
            double p = scale * actualStaGains[globalGroup] * obss.attenuationAt(sta.sfuId(), globalGroup);
            effectivePowers[i] = p;
            if (p < minPower) {
                minPower = p;
            }
            sumPower += p;
        }
        double avgPower = sumPower / groups.length;
        double effSinrDb = (avgPower <= minPower * (1.0 + 1e-12))
                ? DB_PER_NEPER * Math.log(Math.max(1e-12, avgPower))
                : computeEesmDbFromPowers(effectivePowers, minPower, mcs);
        return ArrivalMomentsTable.logisticSuccess(effSinrDb - MCS_THRESHOLD_DB[mcs]);
    }

    public int packetCapacity(RuTree80MHz.RuSize size, int ofdmSymbols, AccessCategory ac, int mcs) {
        double rawBits = size.dataTones * ofdmSymbols * config.spatialStreams() * BITS_PER_DATA_TONE[mcs];
        return (int) (rawBits / ac.bits);
    }

    private double computeMarginDb(
            CachedNodeSinr cached,
            RuTree80MHz.RuNode node,
            double[] reportedGains,
            int offset,
            double scale,
            int mcs) {
        int bit = 1 << mcs;
        if ((cached.computedMcsMask & bit) == 0) {
            double rawEesmDb = cached.nearlyFlat
                    ? cached.avgSinrDb
                    : computeEesmDbOnNode(node, reportedGains, offset, scale, cached.minScaledPower, mcs);
            double roughnessPenalty = intraRoughnessPenaltyDb[node.mode().ordinal()][node.id()][mcs];
            cached.marginDb[mcs] = rawEesmDb - roughnessPenalty - MCS_THRESHOLD_DB[mcs];
            cached.computedMcsMask |= bit;
        }
        return cached.marginDb[mcs];
    }

    private CachedNodeSinr getOrInitNodeCache(
            int staId,
            RuTree80MHz.RuNode node,
            int subblock,
            double[] reportedGains,
            double scale,
            int offset) {
        int cacheIdx = subblock * nodesPerBlock
                + (node.mode() == RuTree80MHz.RuMode.RRU ? 0 : rruNodeCount)
                + node.id();
        CachedNodeSinr cached = sinrCache[staId][cacheIdx];
        if (cached == null) {
            cached = new CachedNodeSinr();
            sinrCache[staId][cacheIdx] = cached;
        }
        if (cached.cycle != currentCycle) {
            double minGain = Double.POSITIVE_INFINITY;
            double sumGain = 0.0;
            for (int g : node.groups()) {
                double val = reportedGains[offset + g];
                if (val < minGain) {
                    minGain = val;
                }
                sumGain += val;
            }
            double avgGain = sumGain / node.groups().length;
            cached.avgSinrDb = DB_PER_NEPER * Math.log(Math.max(1e-12, scale * avgGain));
            cached.minScaledPower = scale * minGain;
            cached.nearlyFlat = avgGain <= minGain * (1.0 + 1e-12);
            cached.computedMcsMask = 0;
            cached.cycle = currentCycle;
        }
        return cached;
    }

    private double baseScale(int staId, RuTree80MHz.RuNode node) {
        return (node.mode() == RuTree80MHz.RuMode.RRU ? rruScaleByStaSize : druScaleByStaSize)[staId][node.size().ordinal()];
    }

    private static double computeEesmDbOnNode(
            RuTree80MHz.RuNode node,
            double[] gains,
            int offset,
            double scale,
            double minPower,
            int mcs) {
        double beta = EESM_BETA[mcs];
        double sumExp = 0.0;
        for (int g : node.groups()) {
            double x = (gains[offset + g] * scale - minPower) / beta;
            double pos = x / EXP_STEP;
            if (pos < EXP_LUT.length - 1) {
                int idx = (int) pos;
                sumExp += EXP_LUT[idx] + (pos - idx) * (EXP_LUT[idx + 1] - EXP_LUT[idx]);
            }
        }
        double effLin = Math.max(1e-12, minPower - beta * Math.log(sumExp / node.groups().length));
        return DB_PER_NEPER * Math.log(effLin);
    }

    private static double computeEesmDbFromPowers(double[] powers, double minPower, int mcs) {
        double beta = EESM_BETA[mcs];
        double sumExp = 0.0;
        for (double p : powers) {
            double x = (p - minPower) / beta;
            double pos = x / EXP_STEP;
            if (pos < EXP_LUT.length - 1) {
                int idx = (int) pos;
                sumExp += EXP_LUT[idx] + (pos - idx) * (EXP_LUT[idx + 1] - EXP_LUT[idx]);
            }
        }
        double effLin = Math.max(1e-12, minPower - beta * Math.log(sumExp / powers.length));
        return DB_PER_NEPER * Math.log(effLin);
    }

    private static double computeIntraRoughnessPenaltyDb(double intraStdDb, int mcs) {
        if (intraStdDb <= 1e-6) {
            return 0.0;
        }
        // Calibrate around MCS operating point q_c = 10^(Gamma_c / 10) / beta_c using 5-point Gauss-Hermite
        double qRef = Math.pow(10.0, MCS_THRESHOLD_DB[mcs] / 10.0) / EESM_BETA[mcs];
        double minExponent = Double.POSITIVE_INFINITY;
        double[] exponents = new double[GH_X.length];
        for (int i = 0; i < GH_X.length; i++) {
            double zDb = Math.sqrt(2.0) * intraStdDb * GH_X[i];
            exponents[i] = qRef * Math.exp(zDb * LN10_OVER_10);
            if (exponents[i] < minExponent) {
                minExponent = exponents[i];
            }
        }
        double weightedExp = 0.0;
        for (int i = 0; i < GH_X.length; i++) {
            weightedExp += GH_W[i] * Math.exp(-(exponents[i] - minExponent));
        }
        double effQ = minExponent - Math.log(weightedExp);
        return Math.max(0.0, 10.0 * Math.log10(qRef / Math.max(1e-9, effQ)));
    }
}
