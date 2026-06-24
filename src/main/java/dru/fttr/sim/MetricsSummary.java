package dru.fttr.sim;

import java.util.List;

public final class MetricsSummary {
    public final AlgorithmType algorithm;
    public final double sigmaFsDb;
    public final int sfuCount;
    public final int staPerSfu;
    public final int samples;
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

    private MetricsSummary(
            AlgorithmType algorithm,
            double sigmaFsDb,
            int sfuCount,
            int staPerSfu,
            int samples,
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
        this.samples = samples;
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

    public static MetricsSummary from(List<MetricsSnapshot> snapshots) {
        if (snapshots.isEmpty()) {
            throw new IllegalArgumentException("snapshots must not be empty");
        }
        AlgorithmType algorithm = snapshots.get(0).algorithm;
        double sigma = snapshots.get(0).sigmaFsDb;
        int sfuCount = snapshots.get(0).sfuCount;
        int staPerSfu = snapshots.get(0).staPerSfu;
        int n = snapshots.size();
        double retransmission = 0.0;
        double mismatch = 0.0;
        double over = 0.0;
        double under = 0.0;
        double voP99 = 0.0;
        double viP99 = 0.0;
        double beP99 = 0.0;
        double bkP99 = 0.0;
        double voAvg = 0.0;
        double viAvg = 0.0;
        double beAvg = 0.0;
        double bkAvg = 0.0;
        double voJitter = 0.0;
        double viJitter = 0.0;
        double beJitter = 0.0;
        double bkJitter = 0.0;
        double dru = 0.0;
        double rruOnly = 0.0;
        double druOnly = 0.0;
        double effectiveThroughput = 0.0;
        double voThroughput = 0.0;
        double viThroughput = 0.0;
        double beThroughput = 0.0;
        double bkThroughput = 0.0;
        double usedTone = 0.0;
        double scheduledSta = 0.0;
        double queueBits = 0.0;
        for (MetricsSnapshot snapshot : snapshots) {
            retransmission += snapshot.retransmissionRatio;
            mismatch += snapshot.mismatchRatio;
            over += snapshot.overGrantRatio;
            under += snapshot.underGrantRatio;
            voP99 += snapshot.voP99DelayMs;
            viP99 += snapshot.viP99DelayMs;
            beP99 += snapshot.beP99DelayMs;
            bkP99 += snapshot.bkP99DelayMs;
            voAvg += snapshot.voAverageDelayMs;
            viAvg += snapshot.viAverageDelayMs;
            beAvg += snapshot.beAverageDelayMs;
            bkAvg += snapshot.bkAverageDelayMs;
            voJitter += snapshot.voJitterMs;
            viJitter += snapshot.viJitterMs;
            beJitter += snapshot.beJitterMs;
            bkJitter += snapshot.bkJitterMs;
            dru += snapshot.druUsageRatio;
            rruOnly += snapshot.rruOnlyUsageRatio;
            druOnly += snapshot.druOnlyUsageRatio;
            effectiveThroughput += snapshot.effectiveThroughputMbps;
            voThroughput += snapshot.voThroughputMbps;
            viThroughput += snapshot.viThroughputMbps;
            beThroughput += snapshot.beThroughputMbps;
            bkThroughput += snapshot.bkThroughputMbps;
            usedTone += snapshot.usedToneRatio;
            scheduledSta += snapshot.scheduledStaRatio;
            queueBits += snapshot.averageQueueBits;
        }
        return new MetricsSummary(
                algorithm, sigma, sfuCount, staPerSfu, n,
                retransmission / n,
                mismatch / n,
                over / n,
                under / n,
                voP99 / n,
                viP99 / n,
                beP99 / n,
                bkP99 / n,
                voAvg / n,
                viAvg / n,
                beAvg / n,
                bkAvg / n,
                voJitter / n,
                viJitter / n,
                beJitter / n,
                bkJitter / n,
                dru / n,
                rruOnly / n,
                druOnly / n,
                effectiveThroughput / n,
                voThroughput / n,
                viThroughput / n,
                beThroughput / n,
                bkThroughput / n,
                usedTone / n,
                scheduledSta / n,
                queueBits / n);
    }

    public static String csvHeader() {
        return "algorithm,sigma_fs,sfu_count,sta_per_sfu,samples,retransmission_ratio,mismatch_ratio,"
                + "over_grant_ratio,under_grant_ratio,vo_p99_delay_ms,vi_p99_delay_ms,"
                + "be_p99_delay_ms,bk_p99_delay_ms,vo_avg_delay_ms,vi_avg_delay_ms,"
                + "be_avg_delay_ms,bk_avg_delay_ms,vo_jitter_ms,vi_jitter_ms,be_jitter_ms,bk_jitter_ms,"
                + "dru_usage_ratio,rru_only_usage,dru_only_usage,effective_throughput_mbps,"
                + "vo_throughput_mbps,vi_throughput_mbps,be_throughput_mbps,bk_throughput_mbps,"
                + "used_tone_ratio,scheduled_sta_ratio,average_queue_bits";
    }

    public String toCsvRow() {
        return String.format(java.util.Locale.US,
                "%s,%.3f,%d,%d,%d,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,"
                        + "%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,"
                        + "%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f",
                algorithm, sigmaFsDb, sfuCount, staPerSfu, samples,
                retransmissionRatio, mismatchRatio, overGrantRatio, underGrantRatio,
                voP99DelayMs, viP99DelayMs, beP99DelayMs, bkP99DelayMs,
                voAverageDelayMs, viAverageDelayMs, beAverageDelayMs, bkAverageDelayMs,
                voJitterMs, viJitterMs, beJitterMs, bkJitterMs,
                druUsageRatio, rruOnlyUsageRatio, druOnlyUsageRatio,
                effectiveThroughputMbps, voThroughputMbps, viThroughputMbps,
                beThroughputMbps, bkThroughputMbps, usedToneRatio, scheduledStaRatio,
                averageQueueBits);
    }
}
