package dru.fttr.sim;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class ScheduleResult {
    public final ModePair modePair;
    public final List<SubblockPlan> subblockPlans;
    public final double[][] expectedServedBits;
    public final double[][] actualSuccessfulBits;
    public final ArrayDeque<Packet>[][] successfulPackets;
    public int attempts;
    public int failures;
    public int druAllocations;
    public int totalAllocations;

    @SuppressWarnings("unchecked")
    ScheduleResult(ModePair modePair, int sfuCount) {
        this.modePair = modePair;
        this.subblockPlans = new ArrayList<>();
        int priorities = PriorityClass.values().length;
        this.expectedServedBits = new double[sfuCount][priorities];
        this.actualSuccessfulBits = new double[sfuCount][priorities];
        this.successfulPackets = new ArrayDeque[sfuCount][priorities];
        for (int s = 0; s < sfuCount; s++) {
            for (int p = 0; p < priorities; p++) {
                successfulPackets[s][p] = new ArrayDeque<>();
            }
        }
    }

    void recordExpectedAllocation(Allocation allocation) {
        int sfu = allocation.sta.sfuIndex;
        int pri = allocation.sta.priority.index();
        expectedServedBits[sfu][pri] += allocation.expectedServedBits;
    }

    void recordTransmission(Allocation allocation, boolean success, double actualBits, List<Packet> deliveredPackets) {
        int sfu = allocation.sta.sfuIndex;
        int pri = allocation.sta.priority.index();
        totalAllocations++;
        if (allocation.mode == ResourceMode.DRU) {
            druAllocations++;
        }
        attempts++;
        if (!success) {
            failures++;
            return;
        }
        for (Packet packet : deliveredPackets) {
            successfulPackets[sfu][pri].add(packet);
        }
        actualSuccessfulBits[sfu][pri] += actualBits;
    }

    public int usedTones() {
        int used = 0;
        for (SubblockPlan plan : subblockPlans) {
            used += plan.usedTones;
        }
        return used;
    }
}
