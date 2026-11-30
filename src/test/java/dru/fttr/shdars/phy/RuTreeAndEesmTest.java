package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Sta;

import java.util.BitSet;
import java.util.SplittableRandom;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class RuTreeAndEesmTest {
    private RuTreeAndEesmTest() {}

    public static void runAll() {
        verifyStandardTreeOrthogonalityAndSegmentSpread();
        verifyLpiPsdPowerDerivation();
        verifyFlatChannelZeroBiasAndMcs0AntiStarvation();
        verifyQuadratureMomentsAgainstMonteCarlo();
    }

    private static void verifyStandardTreeOrthogonalityAndSegmentSpread() {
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
            }
        }
    }

    private static void verifyLpiPsdPowerDerivation() {
        SimulationConfig cfg = SimulationConfig.defaults();
        near(0.0,
                LpiPowerControl.transmitPowerDbm(cfg, 65.0, RuTree80MHz.RuSize.RU484, RuTree80MHz.RuMode.DRU)
                        - LpiPowerControl.transmitPowerDbm(cfg, 65.0, RuTree80MHz.RuSize.RU484, RuTree80MHz.RuMode.RRU),
                1e-12,
                "near-field STA receives 0 dB artificial power boost");
        near(10.0 * Math.log10(69.1 / 40.0),
                LpiPowerControl.transmitPowerDbm(cfg, 82.0, RuTree80MHz.RuSize.RU484, RuTree80MHz.RuMode.DRU)
                        - LpiPowerControl.transmitPowerDbm(cfg, 82.0, RuTree80MHz.RuSize.RU484, RuTree80MHz.RuMode.RRU),
                1e-12,
                "edge PSD-limited STA unlocks +2.38 dB on DRU484");

        SimulationConfig noPsd = cfg.withAblation(2, true, 7, false);
        near(0.0,
                LpiPowerControl.transmitPowerDbm(noPsd, 82.0, RuTree80MHz.RuSize.RU106, RuTree80MHz.RuMode.DRU)
                        - LpiPowerControl.transmitPowerDbm(noPsd, 82.0, RuTree80MHz.RuSize.RU106, RuTree80MHz.RuMode.RRU),
                1e-12,
                "disabling LPI PSD limit removes PSD power gap cleanly");
    }

    private static void verifyFlatChannelZeroBiasAndMcs0AntiStarvation() {
        SimulationConfig flatCfg = SimulationConfig.defaults()
                .withTopology(1, 2, 0.0)
                .withSigmaFsDb(0.0)
                .withChannelDynamics(0, 100.0, 0.0);
        Sta[][] rooms = IndoorTopology.createRooms(flatCfg, 5);
        rooms[0][0] = new Sta(0, 0, 0, AccessCategory.VI, 3.0, 65.0, false);
        rooms[0][1] = new Sta(1, 1, 0, AccessCategory.VO, 12.0, 96.0, true);

        ChannelTruth truth = new ChannelTruth(flatCfg, 5);
        ChannelReport report = new ChannelReport(flatCfg, 5);
        ObssInterference obss = new ObssInterference(flatCfg, 5);
        truth.advanceToCycle(0);
        report.observeCycle(0, truth);
        obss.advanceToCycle(0);

        EesmSinrModel model = new EesmSinrModel(flatCfg, rooms, report, obss);
        model.beginCycle(0);

        RuTree80MHz.RuNode rru484 = firstOfSize(RuTree80MHz.RRU_TREE, RuTree80MHz.RuSize.RU484);
        RuTree80MHz.RuNode dru484 = firstOfSize(RuTree80MHz.DRU_TREE, RuTree80MHz.RuSize.RU484);

        double pRru = model.actualMpduSuccessProbability(rooms[0][0], rru484, 0, 8, truth.actualLinearGain()[0], obss);
        double pDru = model.actualMpduSuccessProbability(rooms[0][0], dru484, 0, 8, truth.actualLinearGain()[0], obss);
        check(pRru > pDru, "on flat channel at equal TX power, RRU strictly exceeds DRU due to 0.5 dB DRU PHY loss");
        check(model.packetCapacity(RuTree80MHz.RuSize.RU484, 57, AccessCategory.VI, 8)
                > model.packetCapacity(RuTree80MHz.RuSize.RU484, 55, AccessCategory.VI, 8),
                "pure RRU 57 symbols carries strictly more MPDUs than DRU 55 symbols");

        // Anti-starvation check: severe 96 dB path-loss STA must fall back to MCS 0 instead of returning null
        EesmSinrModel.CandidateLink fallback = model.evaluateLinkAware(
                rooms[0][1], rru484, 0, 57, report.reportedLinearGain()[1], 2, 5.0, true, 0.0);
        check(fallback != null && fallback.mcs() == 0 && fallback.scheduledPackets() > 0,
                "deep-faded STA must gracefully fall back to MCS 0 rather than starving");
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
