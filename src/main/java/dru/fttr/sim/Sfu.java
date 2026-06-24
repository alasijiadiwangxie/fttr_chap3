package dru.fttr.sim;

import java.util.ArrayDeque;

public final class Sfu {
    public final int index;
    private final ArrayDeque<Packet>[] backlog;

    @SuppressWarnings("unchecked")
    Sfu(int index) {
        this.index = index;
        this.backlog = new ArrayDeque[PriorityClass.values().length];
        for (int i = 0; i < backlog.length; i++) {
            backlog[i] = new ArrayDeque<>();
        }
    }

    public ArrayDeque<Packet> backlog(PriorityClass priority) {
        return backlog[priority.index()];
    }

    public int backlogBits(PriorityClass priority) {
        int total = 0;
        for (Packet packet : backlog(priority)) {
            total += packet.sizeBits;
        }
        return total;
    }
}
