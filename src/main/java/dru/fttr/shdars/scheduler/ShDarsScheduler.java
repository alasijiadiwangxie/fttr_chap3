package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.phy.RuForecast;
import dru.fttr.shdars.config.SchemePolicy.Radio;
import dru.fttr.shdars.traffic.CrnStream;
import java.util.ArrayList;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;
import dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout;

import java.util.List;

/** 每个 80 MHz 子块只比较四个等大小的 RU242。选择映射与光侧授权规则相互独立。 */
public final class ShDarsScheduler {
    public record StaAssignment(int localStaIndex, int subblock, RuTree80MHz.RuNode node,
                                EesmSinrModel.CandidateLink link) {}

    public record SfuSchedule(SubblockModeLayout modeLayout, List<StaAssignment> assignments, double totalScore) {}

    private static final List<RuTree80MHz.RuNode> RRU = slots(RuMode.RRU);
    private static final List<RuTree80MHz.RuNode> DRU = slots(RuMode.DRU);
    private final int subblocks;
    private final long seed;
    private final int sfuCount;
    private final List<SubblockModeLayout> regular, uniform, hybrid;
    private final double[][] r, d;
    private final int[] local;
    private final EesmSinrModel.CandidateLink[] links;
    private final EesmSinrModel model;

    public ShDarsScheduler(SimulationConfig config, EesmSinrModel model) {
        this(config, model, 0);
    }

    public ShDarsScheduler(SimulationConfig config, EesmSinrModel model, long seed) {
        this.seed = seed;
        sfuCount = config.sfuCount();
        this.subblocks = config.subblockCount();
        this.model = model;
        regular = SubblockModeLayout.candidatesFor(subblocks, false, false);
        uniform = SubblockModeLayout.candidatesFor(subblocks, true, false);
        hybrid = SubblockModeLayout.candidatesFor(subblocks, true, true);
        int n = config.stasPerSfu();
        r = new double[4 * subblocks][n];
        d = new double[4 * subblocks][n];
        local = new int[n];
        links = new EesmSinrModel.CandidateLink[n];
    }

    private static List<RuTree80MHz.RuNode> slots(RuMode mode) {
        return RuTree80MHz.of(mode).slots242;
    }

    public SfuSchedule scheduleSfu(RuMode mode, Sfu sfu, int cycle) {
        if (mode == RuMode.RRU) {
            return BlindQueueRruScheduler.schedule(SubblockModeLayout.pureRruDefault(subblocks), RRU, sfu, cycle, model);
        }
        var layout = subblocks == 1 ? SubblockModeLayout.SINGLE_DRU : SubblockModeLayout.DRU_DRU;
        return BlindQueueRruScheduler.schedule(layout, DRU, sfu, cycle, model);
    }

    /** 只改变可用布局与可见成功率。四类业务共用固定的 4、3、2、1 优先权。 */
    public SfuSchedule scheduleSfu(Radio radio, Sfu sfu, int cycle, RuForecast forecast) {
        if (radio == Radio.RRU || radio == Radio.DRU)
            return scheduleSfu(radio == Radio.RRU ? RuMode.RRU : RuMode.DRU, sfu, cycle);
        var candidates = switch (radio) {
            case HYBRID -> hybrid;
            case UNIFORM -> uniform;
            default -> regular;
        };
        int count = 0;
        for (int i = 0; i < sfu.stations.length; i++) {
            int station = (i + cycle) % sfu.stations.length;
            var queue = sfu.staQueues[station];
            if (queue.queue.isEmpty()) continue;
            var sta = queue.sta;
            local[count] = station;
            var link = model.plan(queue);
            links[count] = link;
            double weight = (4.0 - sta.ac().ordinal()) * link.scheduledPackets() * sta.ac().bits;
            for (int slot = 0; slot < r.length; slot++) {
                r[slot][count] = weight * (radio == Radio.BLIND ? 1 : forecast.success(RuMode.RRU, sta, slot));
                if (radio == Radio.HYBRID || radio == Radio.UNIFORM)
                    d[slot][count] = weight * forecast.success(RuMode.DRU, sta, slot);
            }
            count++;
        }
        if (count == 0) return new SfuSchedule(regular.get(0), List.of(), 0);
        int start = CrnStream.stream(seed, CrnStream.DOMAIN_SLOT, cycle * sfuCount + sfu.sfuId).nextInt(r.length);
        var best = LayoutMatcher.choose(candidates, r, d, count, start);
        var assigned = new ArrayList<StaAssignment>(count);
        for (int slot = 0; slot < r.length; slot++) {
            int j = best.stationBySlot()[slot];
            if (j < 0) continue;
            var mode = best.layout().modeAt(slot / 4);
            var node = (mode == RuMode.RRU ? RRU : DRU).get(slot % 4);
            var sta = sfu.stations[local[j]];
            var link = links[j];
            double p = radio == Radio.BLIND ? 1 : forecast.success(mode, sta, slot);
            double mean = link.scheduledPackets() * p;
            var selected = new EesmSinrModel.CandidateLink(link.mcs(), link.scheduledPackets(), mean,
                    (mode == RuMode.RRU ? r : d)[slot][j]);
            assigned.add(new StaAssignment(local[j], slot / 4, node, selected));
        }
        return new SfuSchedule(best.layout(), assigned, best.score());
    }
}
