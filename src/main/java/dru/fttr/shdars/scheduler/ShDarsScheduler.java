package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.UlTbPpduTiming;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.List;

/**
 * MFU 集中式无线协调调度器（SH-DARS 核心调度入口）：
 * 统一路由 B1..SH_DARS 五种策略，集成时延截止期非线性紧迫度、残余风险惩罚、光侧缓存反压与模式切换迟滞。
 */
public final class ShDarsScheduler {
    public record StaAssignment(
            int localStaIndex,
            int subblock,
            RuTree80MHz.RuNode node,
            EesmSinrModel.CandidateLink link) {}

    public record SfuSchedule(
            RuTree80MHz.SubblockModeLayout modeLayout,
            List<StaAssignment> assignments,
            double totalScore) {}

    private static final double[] OPTICAL_BP_SENSITIVITY = {0.05, 0.15, 1.00, 1.40};

    private final SimulationConfig config;
    private final EesmSinrModel sinrModel;
    private final SubblockTreeOptimizer.SubblockGrid[][] gridWorkspace;
    private final double ponFrameCapacityBits;

    public ShDarsScheduler(SimulationConfig config, EesmSinrModel sinrModel) {
        this.config = config;
        this.sinrModel = sinrModel;
        this.ponFrameCapacityBits = config.ponUpstreamGbps() * 1000.0 * config.ponFrameUs();
        this.gridWorkspace = new SubblockTreeOptimizer.SubblockGrid[config.subblockCount()][3];
        for (int b = 0; b < config.subblockCount(); b++) {
            gridWorkspace[b][0] = new SubblockTreeOptimizer.SubblockGrid(
                    RuTree80MHz.DRU_TREE, b, config.stasPerSfu());
            gridWorkspace[b][1] = new SubblockTreeOptimizer.SubblockGrid(
                    RuTree80MHz.RRU_TREE, b, config.stasPerSfu());
            gridWorkspace[b][2] = new SubblockTreeOptimizer.SubblockGrid(
                    RuTree80MHz.RRU_TREE, b, config.stasPerSfu());
        }
    }

    public SfuSchedule scheduleSfu(
            SchemePolicy policy,
            Sfu sfu,
            double[][] reportedLinearGains,
            int cycle,
            long cycleStartUs) {
        int staCount = sfu.stations.length;
        int[] demandPackets = new int[staCount];
        double[] urgencyWeights = new double[staCount];
        boolean anyTraffic = false;

        for (int i = 0; i < staCount; i++) {
            Sta.QueueState qs = sfu.staQueues[i];
            int pkts = qs.schedulablePackets(config.idealBsr());
            demandPackets[i] = pkts;
            if (pkts > 0) {
                anyTraffic = true;
                long headWaitUs = Math.max(0L, cycleStartUs - qs.reportedHeadUs(cycleStartUs, config.idealBsr()));
                AccessCategory ac = qs.sta.ac();
                double ratio = (double) headWaitUs / ac.deadlineUs;
                double urgencyBoost = Math.min(12.0, Math.pow(ratio, config.urgencyExponent()));
                urgencyWeights[i] = ac.weight * (1.0 + urgencyBoost);
            }
        }
        if (!anyTraffic) {
            return new SfuSchedule(
                    RuTree80MHz.SubblockModeLayout.pureRruDefault(config.subblockCount()),
                    List.of(),
                    0.0);
        }

        if (!policy.linkAwareRru) {
            return BlindQueueRruScheduler.schedule(config, sfu, demandPackets, urgencyWeights, sinrModel, cycle);
        }

        double[] bpByAc = new double[AccessCategory.ORDER.length];
        if (policy.enableOpticalBackpressure && config.opticalBackpressureWeight() > 0.0) {
            for (AccessCategory ac : AccessCategory.ORDER) {
                int idx = ac.ordinal();
                double loadRatio = sfu.confirmedBacklogBits(ac) / Math.max(1.0, ponFrameCapacityBits);
                bpByAc[idx] = config.opticalBackpressureWeight() * OPTICAL_BP_SENSITIVITY[idx] * ac.weight * loadRatio;
            }
        }

        List<RuTree80MHz.SubblockModeLayout> candidates = RuTree80MHz.SubblockModeLayout.candidatesFor(
                config.subblockCount(), policy.allowDru, policy.allowHybrid);

        SfuSchedule pureRruPlan = null;
        SfuSchedule bestDruPlan = null;

        for (RuTree80MHz.SubblockModeLayout layout : candidates) {
            SubblockTreeOptimizer.SubblockGrid[] activeGrids = new SubblockTreeOptimizer.SubblockGrid[config.subblockCount()];
            for (int b = 0; b < config.subblockCount(); b++) {
                activeGrids[b] = populateGrid(layout, b, sfu, demandPackets, urgencyWeights, bpByAc,
                        policy.enableRiskPenalty, reportedLinearGains);
            }
            SfuSchedule solved = SubblockTreeOptimizer.solve(layout, activeGrids);
            if (!layout.usesDru()) {
                pureRruPlan = solved;
            } else if (bestDruPlan == null || solved.totalScore() > bestDruPlan.totalScore()) {
                bestDruPlan = solved;
            }
        }

        if (bestDruPlan == null) {
            return pureRruPlan;
        }
        if (pureRruPlan == null) {
            return bestDruPlan;
        }
        double thresholdScore = pureRruPlan.totalScore() * (1.0 + config.modeSwitchHysteresis());
        return bestDruPlan.totalScore() > thresholdScore ? bestDruPlan : pureRruPlan;
    }

    private SubblockTreeOptimizer.SubblockGrid populateGrid(
            RuTree80MHz.SubblockModeLayout layout,
            int block,
            Sfu sfu,
            int[] demandPackets,
            double[] urgencyWeights,
            double[] bpByAc,
            boolean enableRiskPenalty,
            double[][] reportedLinearGains) {
        RuTree80MHz.RuMode mode = layout.modeAt(block);
        int slotType = (mode == RuTree80MHz.RuMode.DRU) ? 0 : (layout.isHybrid() ? 1 : 2);
        SubblockTreeOptimizer.SubblockGrid grid = gridWorkspace[block][slotType];
        if (grid.staCount != sfu.stations.length) {
            grid = new SubblockTreeOptimizer.SubblockGrid(RuTree80MHz.of(mode), block, sfu.stations.length);
            gridWorkspace[block][slotType] = grid;
        } else {
            grid.clearLinks();
        }
        int symbols = UlTbPpduTiming.availableDataSymbols(config, layout);

        for (RuTree80MHz.RuNode node : grid.tree.nodes) {
            if (node.size() == null) {
                continue;
            }
            // IEEE 802.11bn draft constraint: in 160 MHz RRU+DRU hybrid mode, minimum RRU size is 242-tone
            if (layout.isHybrid() && mode == RuTree80MHz.RuMode.RRU && node.size().tones < 242) {
                continue;
            }
            EesmSinrModel.CandidateLink[] row = grid.links[node.id()];
            for (int i = 0; i < sfu.stations.length; i++) {
                if (demandPackets[i] <= 0) {
                    continue;
                }
                Sta sta = sfu.stations[i];
                row[i] = sinrModel.evaluateLinkAware(
                        sta,
                        node,
                        block,
                        symbols,
                        reportedLinearGains[sta.id()],
                        demandPackets[i],
                        urgencyWeights[i],
                        enableRiskPenalty,
                        bpByAc[sta.ac().ordinal()]);
            }
        }
        grid.prepareBounds();
        return grid;
    }
}
