package dru.fttr.shdars.entity;

import java.util.ArrayDeque;

/**
 * 房间从光网络单元（SFU = 室内 Wi-Fi 8 AP + ONU），持有本房间 STA 队列与光侧四优先级队列。
 */
public final class Sfu {
    public record DecodedArrival(Packet packet, double readyUs) {}

    public final int sfuId;
    public final Sta[] stations;
    public final Sta.QueueState[] staQueues;
    private final ArrayDeque<DecodedArrival>[] opticalBacklog;
    private final ArrayDeque<DecodedArrival>[] freshArrivals;
    private final int[] dbrConfirmedPackets;
    private int totalBacklogPackets;

    @SuppressWarnings("unchecked")
    public Sfu(int sfuId, Sta[] stations) {
        this.sfuId = sfuId;
        this.stations = stations;
        this.staQueues = new Sta.QueueState[stations.length];
        for (int i = 0; i < stations.length; i++) {
            staQueues[i] = new Sta.QueueState(stations[i]);
        }
        int acCount = AccessCategory.ORDER.length;
        this.opticalBacklog = new ArrayDeque[acCount];
        this.freshArrivals = new ArrayDeque[acCount];
        for (int a = 0; a < acCount; a++) {
            opticalBacklog[a] = new ArrayDeque<>();
            freshArrivals[a] = new ArrayDeque<>();
        }
        this.dbrConfirmedPackets = new int[acCount];
    }

    public ArrayDeque<DecodedArrival> backlogQueue(AccessCategory ac) {
        return opticalBacklog[ac.ordinal()];
    }

    public ArrayDeque<DecodedArrival> freshQueue(AccessCategory ac) {
        return freshArrivals[ac.ordinal()];
    }

    public int confirmedBacklogPackets(AccessCategory ac) {
        return dbrConfirmedPackets[ac.ordinal()];
    }

    public long confirmedBacklogBits(AccessCategory ac) {
        return (long) dbrConfirmedPackets[ac.ordinal()] * ac.bits;
    }

    public int totalBacklogPackets() {
        return totalBacklogPackets;
    }

    public void addSpilloverToBacklog(AccessCategory ac) {
        ArrayDeque<DecodedArrival> fresh = freshArrivals[ac.ordinal()];
        if (!fresh.isEmpty()) {
            totalBacklogPackets += fresh.size();
            opticalBacklog[ac.ordinal()].addAll(fresh);
            fresh.clear();
        }
    }

    public DecodedArrival pollBacklog(AccessCategory ac) {
        DecodedArrival item = opticalBacklog[ac.ordinal()].removeFirst();
        totalBacklogPackets--;
        return item;
    }

    public void refreshDbrLedger() {
        for (AccessCategory ac : AccessCategory.ORDER) {
            dbrConfirmedPackets[ac.ordinal()] = opticalBacklog[ac.ordinal()].size();
        }
    }
}
