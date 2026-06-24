package dru.fttr.sim;

public enum PriorityClass {
    VO(0, 4.0, 15_000_000.0, 800),
    VI(1, 2.6, 23_000_000.0, 1000),
    BE(2, 1.5, 20_000_000.0, 1500),
    BK(3, 1.0, 15_000_000.0, 1500);

    private final int index;
    public final double weight;
    public final double offeredRateBps;
    public final int packetBytes;

    PriorityClass(int index, double weight, double offeredRateBps, int packetBytes) {
        this.index = index;
        this.weight = weight;
        this.offeredRateBps = offeredRateBps;
        this.packetBytes = packetBytes;
    }

    public int index() {
        return index;
    }

    public int packetBits() {
        return packetBytes * 8;
    }
}
