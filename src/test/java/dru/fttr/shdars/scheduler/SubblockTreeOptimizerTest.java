package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.BitSet;
import java.util.SplittableRandom;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class SubblockTreeOptimizerTest {
    private SubblockTreeOptimizerTest() {}

    public static void runAll() {
        verifyExact295OnThreeChildContentionFixture();
        verifyNearZeroOptimalityGapOnRandomSixStaGrids();
        verifyZeroSpuriousHybridOnFlatNearChannel();
    }

    private static void verifyExact295OnThreeChildContentionFixture() {
        SubblockTreeOptimizer.SubblockGrid g0 = new SubblockTreeOptimizer.SubblockGrid(RuTree80MHz.RRU_TREE, 0, 3);
        SubblockTreeOptimizer.SubblockGrid g1 = new SubblockTreeOptimizer.SubblockGrid(RuTree80MHz.RRU_TREE, 1, 3);
        RuTree80MHz.RuNode rru242 = RuTree80MHz.RRU_TREE.nodes.stream()
                .filter(n -> n.size() == RuTree80MHz.RuSize.RU242)
                .findFirst()
                .orElseThrow();

        // Classic 3-child contention fixture where naive greedy scored only 200 while exact optimum is 295
        double[][] childScores = {{100, 99, 0}, {0, 99, 98}, {98, 0, 1}};
        for (int c = 0; c < 3; c++) {
            int nodeId = rru242.children().get(c).id();
            for (int sta = 0; sta < 3; sta++) {
                if (childScores[c][sta] > 0) {
                    g0.links[nodeId][sta] = new EesmSinrModel.CandidateLink(0, 1, 1.0, 0.0, 1.0, childScores[c][sta]);
                }
            }
        }
        g0.prepareBounds();
        g1.prepareBounds();

        double exact = SubblockTreeOptimizer.exactReferenceScore(g0, g1);
        ShDarsScheduler.SfuSchedule solved = SubblockTreeOptimizer.solve(
                RuTree80MHz.SubblockModeLayout.RRU_RRU,
                new SubblockTreeOptimizer.SubblockGrid[]{g0, g1});
        near(295.0, exact, 1e-9, "exact 3-child oracle score");
        near(295.0, solved.totalScore(), 1e-9, "bidirectional Tree-DP + Hungarian achieves exact 295 (0% gap)");
        verifyValidSchedule(solved);
    }

    private static void verifyNearZeroOptimalityGapOnRandomSixStaGrids() {
        SplittableRandom rng = new SplittableRandom(2026);
        double maxGapPct = 0.0;
        double sumGapPct = 0.0;
        int trials = 40;

        for (int t = 0; t < trials; t++) {
            SubblockTreeOptimizer.SubblockGrid g0 = randomGrid(RuTree80MHz.RRU_TREE, 0, true, rng);
            SubblockTreeOptimizer.SubblockGrid g1 = randomGrid(RuTree80MHz.DRU_TREE, 1, true, rng);
            ShDarsScheduler.SfuSchedule plan = SubblockTreeOptimizer.solve(
                    RuTree80MHz.SubblockModeLayout.RRU_DRU,
                    new SubblockTreeOptimizer.SubblockGrid[]{g0, g1});
            verifyValidSchedule(plan);
            double exact = SubblockTreeOptimizer.exactReferenceScore(g0, g1);
            check(plan.totalScore() <= exact + 1e-7, "solver cannot exceed exact global optimum");
            double gapPct = 100.0 * (exact - plan.totalScore()) / Math.max(1.0, exact);
            sumGapPct += gapPct;
            maxGapPct = Math.max(maxGapPct, gapPct);
        }
        double meanGapPct = sumGapPct / trials;
        System.out.printf(java.util.Locale.ROOT,
                "  [Info] 6-STA adversarial non-monotone synthetic grid mean gap: %.2f%%, max: %.2f%%%n",
                meanGapPct, maxGapPct);
        check(meanGapPct < 3.0, "mean optimality gap across adversarial random 6-STA grids must be < 3.0%");
    }

    private static void verifyZeroSpuriousHybridOnFlatNearChannel() {
        SimulationConfig flatCfg = SimulationConfig.defaults()
                .withTopology(1, 8, 0.0)
                .withSigmaFsDb(0.0)
                .withChannelDynamics(0, 100.0, 0.0);
        Sta[][] rooms = IndoorTopology.createRooms(flatCfg, 88);
        for (int i = 0; i < rooms[0].length; i++) {
            Sta old = rooms[0][i];
            rooms[0][i] = new Sta(old.id(), old.localIndex(), 0, old.ac(), 3.0, 64.0, false);
        }
        ChannelTruth truth = new ChannelTruth(flatCfg, 88);
        ChannelReport report = new ChannelReport(flatCfg, 88);
        ObssInterference obss = new ObssInterference(flatCfg, 88);
        truth.advanceToCycle(0);
        report.observeCycle(0, truth);
        obss.advanceToCycle(0);

        EesmSinrModel sinrModel = new EesmSinrModel(flatCfg, rooms, report, obss);
        sinrModel.beginCycle(0);
        ShDarsScheduler scheduler = new ShDarsScheduler(flatCfg, sinrModel);

        SplittableRandom rng = new SplittableRandom(123);
        for (int trial = 0; trial < 32; trial++) {
            Sfu sfu = new Sfu(0, rooms[0]);
            for (int s = 0; s < rooms[0].length; s++) {
                int count = rooms[0][s].ac() == AccessCategory.VO ? rng.nextInt(1, 3) : rng.nextInt(1, 25);
                long genUs = rng.nextInt(0, 8000);
                for (int k = 0; k < count; k++) {
                    sfu.staQueues[s].enqueue(new Packet((s * 100L) + k, s, 0, rooms[0][s].ac(), genUs));
                }
                sfu.staQueues[s].updateBsrSnapshot(10_000L);
            }
            ShDarsScheduler.SfuSchedule plan = scheduler.scheduleSfu(
                    SchemePolicy.SH_DARS, sfu, report.reportedLinearGain(), trial, 10_000L);
            verifyValidSchedule(plan);
            check(plan.modeLayout() == RuTree80MHz.SubblockModeLayout.RRU_RRU,
                    "flat near-field channel must select pure RRU_RRU 100% of the time without spurious DRU switching");
        }
    }

    private static SubblockTreeOptimizer.SubblockGrid randomGrid(
            RuTree80MHz tree, int block, boolean hybrid, SplittableRandom rng) {
        SubblockTreeOptimizer.SubblockGrid grid = new SubblockTreeOptimizer.SubblockGrid(tree, block, 6);
        for (RuTree80MHz.RuNode node : tree.nodes) {
            if (node.size() == null) {
                continue;
            }
            if (hybrid && tree.mode == RuTree80MHz.RuMode.RRU && node.size().tones < 242) {
                continue;
            }
            for (int s = 0; s < 6; s++) {
                double sc = rng.nextInt(0, 100);
                if (sc > 0) {
                    grid.links[node.id()][s] = new EesmSinrModel.CandidateLink(0, 1, 1.0, 0.0, 1.0, sc);
                }
            }
        }
        grid.prepareBounds();
        return grid;
    }

    public static void verifyValidSchedule(ShDarsScheduler.SfuSchedule plan) {
        BitSet[] usedGroups = {new BitSet(), new BitSet()};
        BitSet usedStas = new BitSet();
        for (ShDarsScheduler.StaAssignment a : plan.assignments()) {
            check(!usedStas.get(a.localStaIndex()), "station assigned more than once across subblocks");
            usedStas.set(a.localStaIndex());
            BitSet mask = new BitSet();
            for (int g : a.node().groups()) {
                mask.set(g);
            }
            check(!usedGroups[a.subblock()].intersects(mask), "overlapping RU tone-groups within subblock");
            usedGroups[a.subblock()].or(mask);
            check(plan.modeLayout().modeAt(a.subblock()) == a.node().mode(), "RU mode must match subblock mode");
            if (plan.modeLayout().isHybrid() && a.node().mode() == RuTree80MHz.RuMode.RRU) {
                check(a.node().size().tones >= 242, "hybrid RRU subblock must enforce >= 242-tone standard limit");
            }
        }
    }
}
