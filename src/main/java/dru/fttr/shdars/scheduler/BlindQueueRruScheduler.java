package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.ArrayList;
import java.util.List;

/** 两种映射共用同一个轮转次序。空队列保留其位置，避免一方的重传改变其他 STA 的频段。 */
public final class BlindQueueRruScheduler {
    private BlindQueueRruScheduler() {}

    static ShDarsScheduler.SfuSchedule schedule(RuTree80MHz.SubblockModeLayout layout,
                                                List<RuTree80MHz.RuNode> slots, Sfu sfu,
                                                int cycle, EesmSinrModel model) {
        int stations = sfu.stations.length;
        int slotCount = layout.subblocks * slots.size();
        int count = Math.min(stations, slotCount);
        List<ShDarsScheduler.StaAssignment> assignments = new ArrayList<>(count);
        double total = 0;
        for (int k = 0; k < slotCount; k++) {
            int local = (cycle + k) % Math.max(stations, slotCount);
            if (local >= stations) continue;
            if (sfu.staQueues[local].queue.isEmpty()) continue;
            var link = model.plan(sfu.staQueues[local]);
            assignments.add(new ShDarsScheduler.StaAssignment(
                    local, k / slots.size(), slots.get(k % slots.size()), link));
            total += link.utilityScore();
        }
        return new ShDarsScheduler.SfuSchedule(layout, assignments, total);
    }
}
