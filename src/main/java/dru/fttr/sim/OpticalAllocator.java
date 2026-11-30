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
            AlgorithmType algorithm,
            int cycle,
            MetricsCollector metrics) {
        double remainingBudget = config.ponBudgetBitsPerWifiCycle();
        int pollStart = Math.floorMod(cycle, Math.max(1, config.sfuCount));
        for (PriorityClass priority : PriorityClass.values()) {
            remainingBudget = allocateBacklogGrants(state, priority, remainingBudget, pollStart, cycle, metrics);
            remainingBudget = allocatePredictedArrivalGrants(
                    state, priority, pregrantNewBits, newArrivals, remainingBudget, pollStart, cycle, metrics);
        }
        moveUnservedArrivalsToBacklog(state, newArrivals);
    }

    private double allocateBacklogGrants(
            SimulationState state,
            PriorityClass priority,
            double remainingBudget,
            int pollStart,
            int cycle,
            MetricsCollector metrics) {
        int priorityIndex = priority.index();
        for (int offset = 0; offset < config.sfuCount; offset++) {
            Sfu sfu = state.sfu(Math.floorMod(pollStart + offset, config.sfuCount));
            grantCreditBits[sfu.index][priorityIndex] = serveGranted(
                    sfu.backlog(priority), grantCreditBits[sfu.index][priorityIndex], cycle, metrics);
            double neededGrant = Math.max(0.0, sfu.backlogBits(priority) - grantCreditBits[sfu.index][priorityIndex]);
            double grant = Math.min(neededGrant, remainingBudget);
            if (grant <= 0.0) {
                continue;
            }
            grantCreditBits[sfu.index][priorityIndex] += grant;
            remainingBudget -= grant;
            grantCreditBits[sfu.index][priorityIndex] = serveGranted(
                    sfu.backlog(priority), grantCreditBits[sfu.index][priorityIndex], cycle, metrics);
        }
        return remainingBudget;
    }

    private double allocatePredictedArrivalGrants(
            SimulationState state,
            PriorityClass priority,
            double[][] pregrantNewBits,
            ArrayDeque<Packet>[][] newArrivals,
            double remainingBudget,
            int pollStart,
            int cycle,
            MetricsCollector metrics) {
        int priorityIndex = priority.index();
        for (int offset = 0; offset < config.sfuCount; offset++) {
            Sfu sfu = state.sfu(Math.floorMod(pollStart + offset, config.sfuCount));
            ArrayDeque<Packet> arrivals = newArrivals[sfu.index][priorityIndex];
            double neededGrant = Math.max(0.0,
                    pregrantNewBits[sfu.index][priorityIndex] - grantCreditBits[sfu.index][priorityIndex]);
            double grant = Math.min(neededGrant, remainingBudget);
            if (grant > 0.0) {
                grantCreditBits[sfu.index][priorityIndex] += grant;
                remainingBudget -= grant;
            }
            grantCreditBits[sfu.index][priorityIndex] = serveNewArrivals(
                    sfu.backlog(priority), arrivals, grantCreditBits[sfu.index][priorityIndex], cycle, metrics);
        }
        return remainingBudget;
    }

    private void moveUnservedArrivalsToBacklog(SimulationState state, ArrayDeque<Packet>[][] newArrivals) {
        for (Sfu sfu : state.sfus()) {
            for (PriorityClass priority : PriorityClass.values()) {
                ArrayDeque<Packet> arrivals = newArrivals[sfu.index][priority.index()];
                while (!arrivals.isEmpty()) {
                    sfu.backlog(priority).add(arrivals.removeFirst());
                }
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
