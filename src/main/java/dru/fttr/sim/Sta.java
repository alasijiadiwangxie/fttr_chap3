package dru.fttr.sim;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class Sta {
    public final int id;
    public final int sfuIndex;
    public final PriorityClass priority;
    public final double baseSinrDb;
    private final ArrayDeque<Packet> queue = new ArrayDeque<>();
    private double perEstimate = 0.0;

    Sta(int id, int sfuIndex, PriorityClass priority, double baseSinrDb) {
        this.id = id;
        this.sfuIndex = sfuIndex;
        this.priority = priority;
        this.baseSinrDb = baseSinrDb;
    }

    public void enqueue(Packet packet) {
        queue.add(packet);
    }

    public void enqueueForTest(Packet packet) {
        enqueue(packet);
    }

    public boolean hasTraffic() {
        return !queue.isEmpty();
    }

    public int queueBits() {
        int total = 0;
        for (Packet packet : queue) {
            total += packet.sizeBits;
        }
        return total;
    }

    public int headOfLineDelayCycles(int cycle) {
        if (queue.isEmpty()) {
            return 0;
        }
        return Math.max(0, cycle - queue.peekFirst().generationCycle);
    }

    public double completableBits(double bitBudget) {
        double completed = 0.0;
        for (Packet packet : queue) {
            if (completed + packet.sizeBits > bitBudget) {
                break;
            }
            completed += packet.sizeBits;
        }
        return completed;
    }

    public List<Packet> consumeBits(double bitBudget) {
        List<Packet> completed = new ArrayList<>();
        int remainingBudget = (int) Math.floor(bitBudget);
        while (!queue.isEmpty()) {
            Packet packet = queue.peekFirst();
            if (packet.sizeBits > remainingBudget) {
                break;
            }
            remainingBudget -= packet.sizeBits;
            completed.add(queue.removeFirst());
        }
        return completed;
    }

    public double perEstimate() {
        return perEstimate;
    }

    public void recordAttempt(boolean success) {
        double sample = success ? 0.0 : 1.0;
        perEstimate = 0.85 * perEstimate + 0.15 * sample;
    }
}
