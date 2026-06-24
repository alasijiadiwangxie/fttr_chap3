package dru.fttr.sim;

import java.util.ArrayDeque;

public final class OpticalAllocator {
    private final SimConfig config;
    private final double[][] grantCreditBits;

    public OpticalAllocator(SimConfig config) {
        this.config = config;
        this.grantCreditBits = new double[config.sfuCount][PriorityClass.values().length];
    }

    public void serve(
            SimulationState state,
            double[][] pregrantNewBits,
            ArrayDeque<Packet>[][] newArrivals,
            int cycle,
            MetricsCollector metrics) {
        for (Sfu sfu : state.sfus()) {
            for (PriorityClass priority : PriorityClass.values()) {
                ArrayDeque<Packet> arrivals = newArrivals[sfu.index][priority.index()];
                int priorityIndex = priority.index();
                grantCreditBits[sfu.index][priorityIndex] += pregrantNewBits[sfu.index][priorityIndex];
                double remainingGrant = serveGranted(
                        sfu.backlog(priority), grantCreditBits[sfu.index][priorityIndex], cycle, metrics);
                grantCreditBits[sfu.index][priorityIndex] = serveNewArrivals(
                        sfu.backlog(priority), arrivals, remainingGrant, cycle, metrics);
            }
        }
    }

    private double serveGranted(ArrayDeque<Packet> queue, double grantBits, int cycle, MetricsCollector metrics) {
        double used = 0.0;
        while (!queue.isEmpty()) {
            Packet packet = queue.peekFirst();
            if (used + packet.sizeBits <= grantBits) {
                used += packet.sizeBits;
                metrics.recordDelivered(queue.removeFirst(), cycle);
            } else {
                break;
            }
        }
        return Math.max(0.0, grantBits - used);
    }

    private double serveNewArrivals(
            ArrayDeque<Packet> backlog,
            ArrayDeque<Packet> arrivals,
            double grantBits,
            int cycle,
            MetricsCollector metrics) {
        while (!arrivals.isEmpty()) {
            Packet packet = arrivals.peekFirst();
            if (packet.sizeBits <= grantBits) {
                grantBits -= packet.sizeBits;
                metrics.recordDelivered(arrivals.removeFirst(), cycle);
            } else {
                backlog.add(arrivals.removeFirst());
            }
        }
        return grantBits;
    }
}
