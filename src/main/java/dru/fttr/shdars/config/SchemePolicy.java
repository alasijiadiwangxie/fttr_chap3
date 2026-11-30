package dru.fttr.shdars.config;

import dru.fttr.shdars.entity.AccessCategory;

/**
 * 五组递进对比与消融方案定义：
 * B1 (传统盲连续 RRU + 理论物理容量预授权) -> B2 (频选感知最优纯 RRU + 无偏均值预授权)
 * -> B3 (全频段统一模式 DARS + 无偏均值预授权) -> B4 (子块混合 + 无偏均值预授权)
 * -> SH_DARS (子块混合 + 光反压 + 均值-方差风险感知预授权).
 */
public enum SchemePolicy {
    B1_BLIND_RRU_RAW(
            "B1",
            false,
            false,
            false,
            false,
            false,
            PreGrantMode.RAW_SCHEDULED),
    B2_LINK_AWARE_RRU_MEAN(
            "B2",
            false,
            false,
            true,
            true,
            false,
            PreGrantMode.UNBIASED_MEAN),
    B3_FULL_MODE_DARS(
            "B3",
            true,
            false,
            true,
            true,
            false,
            PreGrantMode.UNBIASED_MEAN),
    B4_HYBRID_MEAN(
            "B4",
            true,
            true,
            true,
            true,
            true,
            PreGrantMode.UNBIASED_MEAN),
    SH_DARS(
            "SH_DARS",
            true,
            true,
            true,
            true,
            true,
            PreGrantMode.RISK_QUANTILE);

    public static final SchemePolicy[] ALL = values();

    public enum PreGrantMode {
        RAW_SCHEDULED,
        UNBIASED_MEAN,
        RISK_QUANTILE;

        public int requestPackets(
                AccessCategory ac,
                int scheduledPackets,
                double meanPackets,
                double packetVariance,
                double kappaScale) {
            if (scheduledPackets <= 0) {
                return 0;
            }
            return switch (this) {
                case RAW_SCHEDULED -> scheduledPackets;
                case UNBIASED_MEAN -> Math.max(0, Math.min(scheduledPackets, (int) Math.round(meanPackets)));
                case RISK_QUANTILE -> {
                    double margin = kappaScale * ac.kappa;
                    if (margin <= 0.0) {
                        yield Math.max(0, Math.min(scheduledPackets, (int) Math.round(meanPackets)));
                    }
                    double target = meanPackets + margin * Math.sqrt(Math.max(0.0, packetVariance));
                    yield Math.max(0, Math.min(scheduledPackets, (int) Math.ceil(target - 1e-9)));
                }
            };
        }
    }

    public final String shortName;
    public final boolean allowDru;
    public final boolean allowHybrid;
    public final boolean linkAwareRru;
    public final boolean enableRiskPenalty;
    public final boolean enableOpticalBackpressure;
    public final PreGrantMode preGrantMode;

    SchemePolicy(
            String shortName,
            boolean allowDru,
            boolean allowHybrid,
            boolean linkAwareRru,
            boolean enableRiskPenalty,
            boolean enableOpticalBackpressure,
            PreGrantMode preGrantMode) {
        this.shortName = shortName;
        this.allowDru = allowDru;
        this.allowHybrid = allowHybrid;
        this.linkAwareRru = linkAwareRru;
        this.enableRiskPenalty = enableRiskPenalty;
        this.enableOpticalBackpressure = enableOpticalBackpressure;
        this.preGrantMode = preGrantMode;
    }
}
