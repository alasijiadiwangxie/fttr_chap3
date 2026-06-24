package dru.fttr.sim;

public final class MetricsSnapshot {
    public final AlgorithmType algorithm;
    public final double sigmaFsDb;
    public final int sfuCount;
    public final int staPerSfu;
    public final int seed;
    public final double retransmissionRatio;
    public final double mismatchRatio;
    public final double overGrantRatio;
    public final double underGrantRatio;
    public final double voP99DelayMs;
    public final double viP99DelayMs;
    public final double beP99DelayMs;
    public final double bkP99DelayMs;
    public final double voAverageDelayMs;
    public final double viAverageDelayMs;
    public final double beAverageDelayMs;
    public final double bkAverageDelayMs;
    public final double voJitterMs;
    public final double viJitterMs;
    public final double beJitterMs;
    public final double bkJitterMs;
    public final double druUsageRatio;
    public final double rruOnlyUsageRatio;
    public final double druOnlyUsageRatio;
    public final double effectiveThroughputMbps;
    public final double voThroughputMbps;
    public final double viThroughputMbps;
    public final double beThroughputMbps;
    public final double bkThroughputMbps;
    public final double usedToneRatio;
    public final double scheduledStaRatio;
    public final double averageQueueBits;

    MetricsSnapshot(
            AlgorithmType algorithm,
            double sigmaFsDb,
            int staPerSfu,
            int seed,
            double retransmissionRatio,
            double mismatchRatio,
            double overGrantRatio,
            double underGrantRatio,
            double voP99DelayMs,
            double viP99DelayMs,
            double druUsageRatio,
            double rruOnlyUsageRatio,
            double druOnlyUsageRatio,
            double beThroughputMbps,
            double bkThroughputMbps,
            double usedToneRatio,
            double scheduledStaRatio,
            double averageQueueBits) {
        this(
                algorithm, sigmaFsDb, SimConfig.defaults().sfuCount, staPerSfu, seed,
                retransmissionRatio, mismatchRatio, overGrantRatio, underGrantRatio,
                voP99DelayMs, viP99DelayMs, 0.0, 0.0,
                0.0, 0.0, 0.0, 0.0,
                0.0, 0.0, 0.0, 0.0,
                druUsageRatio, rruOnlyUsageRatio, druOnlyUsageRatio,
                beThroughputMbps + bkThroughputMbps, 0.0, 0.0, beThroughputMbps, bkThroughputMbps,
                usedToneRatio, scheduledStaRatio, averageQueueBits);
    }

    MetricsSnapshot(
            AlgorithmType algorithm,
            double sigmaFsDb,
            int sfuCount,
            int staPerSfu,
            int seed,
            double retransmissionRatio,
            double mismatchRatio,
            double overGrantRatio,
            double underGrantRatio,
            double voP99DelayMs,
            double viP99DelayMs,
            double beP99DelayMs,
            double bkP99DelayMs,
            double voAverageDelayMs,
            double viAverageDelayMs,
            double beAverageDelayMs,
            double bkAverageDelayMs,
            double voJitterMs,
            double viJitterMs,
            double beJitterMs,
            double bkJitterMs,
            double druUsageRatio,
            double rruOnlyUsageRatio,
            double druOnlyUsageRatio,
            double effectiveThroughputMbps,
            double voThroughputMbps,
            double viThroughputMbps,
            double beThroughputMbps,
            double bkThroughputMbps,
            double usedToneRatio,
            double scheduledStaRatio,
            double averageQueueBits) {
        this.algorithm = algorithm;
        this.sigmaFsDb = sigmaFsDb;
        this.sfuCount = sfuCount;
        this.staPerSfu = staPerSfu;
        this.seed = seed;
        this.retransmissionRatio = retransmissionRatio;
        this.mismatchRatio = mismatchRatio;
        this.overGrantRatio = overGrantRatio;
        this.underGrantRatio = underGrantRatio;
        this.voP99DelayMs = voP99DelayMs;
        this.viP99DelayMs = viP99DelayMs;
        this.beP99DelayMs = beP99DelayMs;
        this.bkP99DelayMs = bkP99DelayMs;
        this.voAverageDelayMs = voAverageDelayMs;
        this.viAverageDelayMs = viAverageDelayMs;
        this.beAverageDelayMs = beAverageDelayMs;
        this.bkAverageDelayMs = bkAverageDelayMs;
        this.voJitterMs = voJitterMs;
        this.viJitterMs = viJitterMs;
        this.beJitterMs = beJitterMs;
        this.bkJitterMs = bkJitterMs;
        this.druUsageRatio = druUsageRatio;
        this.rruOnlyUsageRatio = rruOnlyUsageRatio;
        this.druOnlyUsageRatio = druOnlyUsageRatio;
        this.effectiveThroughputMbps = effectiveThroughputMbps;
        this.voThroughputMbps = voThroughputMbps;
        this.viThroughputMbps = viThroughputMbps;
        this.beThroughputMbps = beThroughputMbps;
        this.bkThroughputMbps = bkThroughputMbps;
        this.usedToneRatio = usedToneRatio;
        this.scheduledStaRatio = scheduledStaRatio;
        this.averageQueueBits = averageQueueBits;
    }
}
