package dru.fttr.shdars.entity;

/**
 * IEEE 802.11 四类标准业务类别（Access Category）参数、可靠性门限与预授权风险系数。
 */
public enum AccessCategory {
    VO(256, 5_000, 5.0, 0.80, 0.94, 1.2, 1.28, 0.4096),
    VI(1_200, 12_000, 3.5, 0.50, 0.90, 0.9, 0.84, 35.0),
    BE(1_500, 80_000, 1.5, 0.10, 0.70, 0.3, 0.0, 45.0),
    BK(1_500, 250_000, 1.0, 0.05, 0.70, 0.3, 0.0, 25.0);

    public static final AccessCategory[] ORDER = values();

    public final int bytes;
    public final int bits;
    public final int deadlineUs;
    public final double weight;
    public final double riskLambda;
    public final double minSuccess;
    public final double safetyZeta;
    public final double kappa;
    public final double offeredRateMbps;

    AccessCategory(
            int bytes,
            int deadlineUs,
            double weight,
            double riskLambda,
            double minSuccess,
            double safetyZeta,
            double kappa,
            double offeredRateMbps) {
        this.bytes = bytes;
        this.bits = bytes * 8;
        this.deadlineUs = deadlineUs;
        this.weight = weight;
        this.riskLambda = riskLambda;
        this.minSuccess = minSuccess;
        this.safetyZeta = safetyZeta;
        this.kappa = kappa;
        this.offeredRateMbps = offeredRateMbps;
    }
}
