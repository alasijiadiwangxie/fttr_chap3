package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.UlTbPpduTiming;

import java.util.BitSet;
import java.util.SplittableRandom;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class RuTreeAndEesmTest {
    private RuTreeAndEesmTest() {}

    public static void runAll() {
        verifyTreeOrthogonalityAndSegmentSpread();
        verifyCommonPowerTimingAndRate();
        verifyEqualEndpointsAndPartialInterference();
        verifyHistoricalForecast();
        verifyQuadratureMomentsAgainstMonteCarlo();
    }

    private static void verifyTreeOrthogonalityAndSegmentSpread() {
        check(RuTree80MHz.RRU_TREE.nodes.size() == 67, "RRU 80MHz tree must have 67 nodes");
        check(RuTree80MHz.DRU_TREE.nodes.size() == 31, "DRU 80MHz tree must have 31 nodes");

        for (RuTree80MHz.RuMode mode : RuTree80MHz.RuMode.values()) {
            for (RuTree80MHz.RuNode node : RuTree80MHz.of(mode).nodes) {
                BitSet parentSet = toBitSet(node.groups());
                check(parentSet.cardinality() == node.groups().length, "duplicate tone-group index in node");
                BitSet childUnion = new BitSet();
                for (RuTree80MHz.RuNode child : node.children()) {
                    BitSet childSet = toBitSet(child.groups());
                    check(!childUnion.intersects(childSet), "sibling RU nodes must be strictly orthogonal");
                    childUnion.or(childSet);
                    BitSet diff = (BitSet) childSet.clone();
                    diff.andNot(parentSet);
                    check(diff.isEmpty(), "child RU tone-groups must be subset of parent");
                }
                if (mode == RuTree80MHz.RuMode.DRU && node.size() != null) {
                    check(node.coveredSegments20Mhz() == 4, "every 80MHz-DBW DRU must span all four 20MHz segments");
                }
                if (node.size() == RuTree80MHz.RuSize.RU242) {
                    check(node.groups().length == 36, "same number of groups for both RU242 mappings");
                    int stride = mode == RuTree80MHz.RuMode.RRU ? 1 : 4;
                    for (int i = 1; i < 36; i++) {
                        check(node.groups()[i] - node.groups()[i - 1] == stride, "RU242 frequency spacing");
                    }
                }
            }
        }
    }

    private static Sta.QueueState queued(Sta sta, int count) {
        Sta.QueueState queue = new Sta.QueueState(sta);
        for (int i = 0; i < count; i++) {
            queue.enqueue(new Packet(i, sta.id(), sta.sfuId(), sta.ac(), 0));
        }
        return queue;
    }

    private static void verifyCommonPowerTimingAndRate() {
        SimulationConfig cfg = SimulationConfig.defaults().withMapping(SimulationConfig.SinrMapping.EESM)
                .withTopology(1, 2, 0.5);
        Sta center = new Sta(0, 0, 0, AccessCategory.VI, 3.0, 65.0, false);
        Sta edge = new Sta(1, 1, 0, AccessCategory.VO, 12.0, 110.0, true);
        EesmSinrModel model = new EesmSinrModel(cfg, new Sta[][]{{center, edge}});
        near(7.0, LpiPowerControl.transmitPowerDbm(cfg, center.pathLossDb()), 1e-12, "target RSSI");
        near(18.0, LpiPowerControl.transmitPowerDbm(cfg, edge.pathLossDb()), 1e-12, "common power cap");
        check(UlTbPpduTiming.availableDataSymbols(cfg) == 57, "same RU242 symbol budget");
        near(907.2, UlTbPpduTiming.ppduDecodeReadyOffsetUs(cfg), 1e-12, "PPDU decode time in us");
        near(Math.pow(10.0, 0.7) * 839.2, model.txEnergyNj(center), 1e-9, "mW times us equals nJ");
        EesmSinrModel.CandidateLink link = model.plan(queued(center, 50));
        check(link.mcs() == 9 && link.scheduledPackets() == 18,
                "34.2 dB nominal SNR with 6 dB margin, 234 data tones and two streams");
        EesmSinrModel.CandidateLink fallback = model.plan(queued(edge, 2));
        check(fallback != null && fallback.mcs() == 0 && fallback.scheduledPackets() > 0,
                "deep-faded STA must gracefully fall back to MCS 0 rather than starving");
    }

    private static void verifyEqualEndpointsAndPartialInterference() {
        SimulationConfig cfg = SimulationConfig.defaults().withMapping(SimulationConfig.SinrMapping.EESM)
                .withTopology(1, 1, 0.0).withSigmaFsDb(0.0);
        Sta sta = new Sta(0, 0, 0, AccessCategory.VI, 3.0, 65.0, false);
        EesmSinrModel model = new EesmSinrModel(cfg, new Sta[][]{{sta}});
        EesmSinrModel cesm = new EesmSinrModel(cfg.withMapping(SimulationConfig.SinrMapping.CESM), new Sta[][]{{sta}});
        ChannelTruth truth = new ChannelTruth(cfg, 5);
        truth.advanceToCycle(0);
        double[] gains = truth.actualLinearGain()[0];
        RuTree80MHz.RuNode rru = firstOfSize(RuTree80MHz.RRU_TREE, RuTree80MHz.RuSize.RU242);
        RuTree80MHz.RuNode dru = firstOfSize(RuTree80MHz.DRU_TREE, RuTree80MHz.RuSize.RU242);
        boolean sawSingleHit = false;
        for (double p : new double[]{0.0, 0.25, 1.0}) {
            ObssInterference obss = new ObssInterference(cfg.withInterference(p, 10.0), 5);
            for (int cycle = 0; cycle < 16; cycle++) {
                obss.advanceToCycle(cycle);
                for (int b = 0; b < cfg.subblockCount(); b++) {
                    int offset = b * 144;
                    int hits = 0;
                    for (int seg = 0; seg < 4; seg++) {
                        if (obss.attenuationAt(0, offset + seg * 36) < 1.0) hits++;
                    }
                    sawSingleHit |= hits == 1;
                    double pRru = model.actualMpduSuccessProbability(sta, rru, b, gains, obss);
                    double pDru = model.actualMpduSuccessProbability(sta, dru, b, gains, obss);
                    double firstHit = obss.attenuationAt(0, offset) < 1.0 ? 1.0 : 0.0;
                    near(expectedMcs9Success(firstHit), pRru, 1e-12, "RRU sees only the first segment");
                    near(expectedMcs9Success(hits / 4.0), pDru, 1e-12, "DRU sees nine groups per segment");
                    double snr = LpiPowerControl.toneNoiseRatioScale(cfg, sta.pathLossDb());
                    double equivalent = Math.pow(1 + snr, 1 - hits / 4.0) * Math.pow(1 + 0.1 * snr, hits / 4.0) - 1;
                    near(ArrivalMomentsTable.logisticSuccess(10 * Math.log10(equivalent) - 26.2),
                            cesm.actualMpduSuccessProbability(sta, dru, b, gains, obss), 1e-12,
                            "capacity mapping preserves mean per-group capacity");
                    if (hits == 0 || hits == 4) {
                        near(pRru, pDru, 0.0, "uniform SINR gives exactly equal success probabilities");
                    }
                }
            }
        }
        check(sawSingleHit, "fixture must include a single interfered segment");
    }

    private static double expectedMcs9Success(double hitFraction) {
        // 两种 SINR 值的直接加权式。每流噪声预算对应 242 个子载波，命中损失为 10 dB。
        double noiseDbm = -174.0 + 6.0 + 10.0 * Math.log10(242 * 78_125.0);
        double snr = Math.pow(10.0, (-58.0 - noiseDbm) / 10.0) / 2.0;
        double meanExp = (1.0 - hitFraction) * Math.exp(-snr / 62.0)
                + hitFraction * Math.exp(-0.1 * snr / 62.0);
        double effectiveDb = 10.0 * Math.log10(-62.0 * Math.log(meanExp));
        return 1.0 / (1.0 + Math.exp((26.2 - effectiveDb) / 0.85));
    }

    private static void verifyHistoricalForecast() {
        SimulationConfig cfg = SimulationConfig.defaults().withMapping(SimulationConfig.SinrMapping.EESM)
                .withTopology(1, 1, 0.0);
        Sta sta = new Sta(0, 0, 0, AccessCategory.VI, 3.0, 65.0, false);
        EesmSinrModel model = new EesmSinrModel(cfg, new Sta[][]{{sta}});
        Sta.QueueState queue = queued(sta, 5);
        near(5.0, model.plan(queue).meanPackets(), 0.0, "cold start uses scheduled count");
        queue.recordDecodeOutcome(true);
        queue.recordDecodeOutcome(false);
        queue.recordDecodeOutcome(true);
        EesmSinrModel.CandidateLink issued = model.plan(queue);
        queue.recordDecodeOutcome(false);
        near(10.0 / 3, issued.meanPackets(), 1e-12, "issued forecast excludes current outcome");
        EesmSinrModel.CandidateLink next = model.plan(queue);
        near(2.5, next.meanPackets(), 1e-12, "next forecast includes the completed attempt");
        check(next.mcs() == issued.mcs() && next.scheduledPackets() == issued.scheduledPackets(),
                "updating the optical estimate leaves the radio plan unchanged");
    }

    private static void verifyQuadratureMomentsAgainstMonteCarlo() {
        ArrivalMomentsTable.DecodeMoments exact = ArrivalMomentsTable.integrateSimpson(2.0, 3.8, 2048);
        ArrivalMomentsTable lut = new ArrivalMomentsTable(3.8);
        ArrivalMomentsTable.DecodeMoments approx = lut.lookupMoments(2.0);
        near(exact.meanProb(), approx.meanProb(), 1e-3, "LUT mean matches fine Simpson integral");
        near(exact.probVariance(), approx.probVariance(), 1e-3, "LUT variance matches fine Simpson integral");

        SplittableRandom rng = new SplittableRandom(777);
        int trials = 60_000;
        double sum = 0.0;
        double sumSq = 0.0;
        for (int t = 0; t < trials; t++) {
            double p = ArrivalMomentsTable.logisticSuccess(2.0 + 3.8 * rng.nextGaussian());
            int succ = 0;
            for (int k = 0; k < 10; k++) {
                if (rng.nextDouble() < p) {
                    succ++;
                }
            }
            sum += succ;
            sumSq += (double) succ * succ;
        }
        double mcMean = sum / trials;
        double mcVar = sumSq / trials - mcMean * mcMean;
        near(10.0 * approx.meanProb(), mcMean, 0.08, "Monte Carlo shared-fading batch mean");
        near(ArrivalMomentsTable.totalPacketVariance(10, approx), mcVar, 0.30, "Monte Carlo shared-fading batch variance");
    }

    private static RuTree80MHz.RuNode firstOfSize(RuTree80MHz tree, RuTree80MHz.RuSize sz) {
        return tree.nodes.stream().filter(n -> n.size() == sz).findFirst().orElseThrow();
    }

    private static BitSet toBitSet(int[] arr) {
        BitSet bs = new BitSet();
        for (int v : arr) {
            bs.set(v);
        }
        return bs;
    }
}
