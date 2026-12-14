package dru.fttr.shdars.config;

import java.util.List;

/** 同一无线轨迹分别交给三种光授权规则。 */
public enum SchemePolicy {
    RRU_REPORT(Radio.RRU, PreGrantMode.REPORT),
    RRU_PLAN(Radio.RRU, PreGrantMode.PLAN),
    RRU_PREDICT(Radio.RRU, PreGrantMode.PREDICT),
    DRU_REPORT(Radio.DRU, PreGrantMode.REPORT),
    DRU_PLAN(Radio.DRU, PreGrantMode.PLAN),
    DRU_PREDICT(Radio.DRU, PreGrantMode.PREDICT),

    BENCHMARK(Radio.BLIND, PreGrantMode.PLAN),
    RRU_AWARE(Radio.AWARE, PreGrantMode.PREDICT),
    DARS(Radio.UNIFORM, PreGrantMode.PREDICT),
    SH_DARS_RAW(Radio.HYBRID, PreGrantMode.PLAN),
    SH_DARS(Radio.HYBRID, PreGrantMode.PREDICT);

    public enum Radio { RRU, DRU, BLIND, AWARE, UNIFORM, HYBRID }
    public static final List<SchemePolicy> CONTROL = List.of(RRU_REPORT, RRU_PLAN, RRU_PREDICT,
            DRU_REPORT, DRU_PLAN, DRU_PREDICT);
    public static final List<SchemePolicy> STUDY = List.of(BENCHMARK, RRU_AWARE, DARS, SH_DARS_RAW, SH_DARS);

    public enum PreGrantMode {
        REPORT, PLAN, PREDICT;

        public double estimate(int scheduledPackets, double meanPackets) {
            return switch (this) {
                case REPORT -> 0;
                case PLAN -> scheduledPackets;
                case PREDICT -> Math.min(scheduledPackets, Math.max(0, meanPackets));
            };
        }

        public int requestPackets(int scheduledPackets, double meanPackets) {
            return (int) Math.round(estimate(scheduledPackets, meanPackets));
        }
    }

    public final Radio radio;
    public final PreGrantMode preGrantMode;

    SchemePolicy(Radio radio, PreGrantMode preGrantMode) {
        this.radio = radio;
        this.preGrantMode = preGrantMode;
    }
}
