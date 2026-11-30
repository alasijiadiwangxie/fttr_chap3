package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.UlTbPpduTiming;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;

/**
 * 传统 Cd-CRS 类基线（B1: Blind-RRU + Raw-PreGrant）无线调度器：
 * 按优先级与队列长度顺序贪心分配标准连续 RRU 树节点，不感知子带级频率选择性衰落位置。
 */
public final class BlindQueueRruScheduler {
    private static final RuTree80MHz.RuSize[] ORDERED_SIZES = {
        RuTree80MHz.RuSize.RU26,
        RuTree80MHz.RuSize.RU52,
        RuTree80MHz.RuSize.RU106,
        RuTree80MHz.RuSize.RU242,
        RuTree80MHz.RuSize.RU484,
        RuTree80MHz.RuSize.RU996
    };

    private BlindQueueRruScheduler() {}

    public static ShDarsScheduler.SfuSchedule schedule(
            SimulationConfig config,
            Sfu sfu,
            int[] demandPackets,
            double[] urgencyWeights,
            EesmSinrModel sinrModel,
            int cycle) {
        RuTree80MHz.SubblockModeLayout layout = RuTree80MHz.SubblockModeLayout.pureRruDefault(config.subblockCount());
        int symbols = UlTbPpduTiming.availableDataSymbols(config, layout);
        int staCount = sfu.stations.length;
        int rotation = Math.floorMod(cycle, Math.max(1, staCount));

        List<Integer> orderedStas = new ArrayList<>(staCount);
        for (int i = 0; i < staCount; i++) {
            if (demandPackets[i] > 0) {
                orderedStas.add(i);
            }
        }
        orderedStas.sort(Comparator
                .comparingDouble((Integer idx) -> -(urgencyWeights[idx] * Math.log1p(demandPackets[idx])))
                .thenComparingInt(idx -> Math.floorMod(idx - rotation, staCount)));

        BitSet[] occupiedGroups = new BitSet[config.subblockCount()];
        for (int b = 0; b < occupiedGroups.length; b++) {
            occupiedGroups[b] = new BitSet(config.toneGroupsPerSubblock());
        }

        List<ShDarsScheduler.StaAssignment> assignments = new ArrayList<>();
        double totalScore = 0.0;

        for (int localIdx : orderedStas) {
            Sta sta = sfu.stations[localIdx];
            int needed = demandPackets[localIdx];
            double w = urgencyWeights[localIdx];

            ShDarsScheduler.StaAssignment chosen = null;
            ShDarsScheduler.StaAssignment largestAvailable = null;

            for (int block = 0; block < config.subblockCount() && chosen == null; block++) {
                for (RuTree80MHz.RuSize sz : ORDERED_SIZES) {
                    RuTree80MHz.RuNode freeNode = findFirstFreeNode(occupiedGroups[block], sz);
                    if (freeNode == null) {
                        continue;
                    }
                    EesmSinrModel.CandidateLink link = sinrModel.evaluateBlindWidebandRru(
                            sta, freeNode, symbols, needed, w);
                    if (link == null) {
                        continue;
                    }
                    ShDarsScheduler.StaAssignment candidate = new ShDarsScheduler.StaAssignment(
                            localIdx, block, freeNode, link);
                    largestAvailable = candidate;
                    if (link.scheduledPackets() >= needed) {
                        chosen = candidate;
                        break;
                    }
                }
            }
            if (chosen == null) {
                chosen = largestAvailable;
            }
            if (chosen != null) {
                for (int g : chosen.node().groups()) {
                    occupiedGroups[chosen.subblock()].set(g);
                }
                assignments.add(chosen);
                totalScore += chosen.link().utilityScore();
            }
        }

        return new ShDarsScheduler.SfuSchedule(layout, List.copyOf(assignments), totalScore);
    }

    private static RuTree80MHz.RuNode findFirstFreeNode(BitSet occupied, RuTree80MHz.RuSize targetSize) {
        for (RuTree80MHz.RuNode node : RuTree80MHz.RRU_TREE.nodes) {
            if (node.size() != targetSize) {
                continue;
            }
            boolean free = true;
            for (int g : node.groups()) {
                if (occupied.get(g)) {
                    free = false;
                    break;
                }
            }
            if (free) {
                return node;
            }
        }
        return null;
    }
}
