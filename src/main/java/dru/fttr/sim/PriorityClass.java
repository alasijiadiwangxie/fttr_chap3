package dru.fttr.sim;

public enum PriorityClass {
    VO(0, 6.0, 15_000_000.0, 800),
    VI(1, 3.0, 20_000_000.0, 1000),
    BE(2, 1.6, 20_000_000.0, 1500),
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

    public double darsPriorityFactor() {
        return weight;
    }
}
