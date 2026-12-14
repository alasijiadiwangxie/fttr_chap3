package dru.fttr.shdars.entity;

/** 服务顺序、单包净载荷、截止期和负载系数为 1 时的输入速率，均为实验设定。 */
public enum AccessCategory {
    VO(256, 5_000, 0.4096),
    VI(1_200, 12_000, 35.0),
    BE(1_500, 80_000, 45.0),
    BK(1_500, 250_000, 25.0);

    public static final AccessCategory[] ORDER = values();

    public final int bytes;
    public final int bits;
    public final int deadlineUs;
    public final double offeredRateMbps;

    AccessCategory(int bytes, int deadlineUs, double offeredRateMbps) {
        this.bytes = bytes;
        this.bits = bytes * 8;
        this.deadlineUs = deadlineUs;
        this.offeredRateMbps = offeredRateMbps;
    }
}
