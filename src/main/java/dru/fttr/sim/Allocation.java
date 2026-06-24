package dru.fttr.sim;

public final class Allocation {
    public final Sta sta;
    public final int subblockIndex;
    public final ResourceMode mode;
    public final int ruSize;
    public final double startBin;
    public final double[] mask;
    public final double pSucc;
    public final double serviceCapacityBits;
    public final double expectedServedBits;
    public final double score;

    Allocation(
            Sta sta,
            int subblockIndex,
            ResourceMode mode,
            int ruSize,
            double startBin,
            double[] mask,
            double pSucc,
            double serviceCapacityBits,
            double expectedServedBits,
            double score) {
        this.sta = sta;
        this.subblockIndex = subblockIndex;
        this.mode = mode;
        this.ruSize = ruSize;
        this.startBin = startBin;
        this.mask = mask;
        this.pSucc = pSucc;
        this.serviceCapacityBits = serviceCapacityBits;
        this.expectedServedBits = expectedServedBits;
        this.score = score;
    }
}
