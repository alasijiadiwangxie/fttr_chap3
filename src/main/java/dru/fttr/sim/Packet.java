package dru.fttr.sim;

public final class Packet {
    public final PriorityClass priority;
    public final int generationCycle;
    public final int sizeBits;

    public Packet(PriorityClass priority, int generationCycle, int sizeBits) {
        this.priority = priority;
        this.generationCycle = generationCycle;
        this.sizeBits = sizeBits;
    }
}
