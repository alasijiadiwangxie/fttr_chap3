package dru.fttr.sim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ResultsWriter {
    private ResultsWriter() {
    }

    public static List<MetricsSummary> writeAll(Path outputDir, List<MetricsSnapshot> snapshots) throws IOException {
        Files.createDirectories(outputDir);
        writeRaw(outputDir.resolve("per_seed_results.csv"), snapshots);
        List<MetricsSummary> summaries = summarize(snapshots);
        writeSummary(outputDir.resolve("summary_results.csv"), summaries);
        return summaries;
    }

    public static List<MetricsSummary> writeAllByStaCount(Path outputDir, List<MetricsSnapshot> snapshots)
            throws IOException {
        return writeAll(outputDir, snapshots);
    }

    public static List<MetricsSummary> writeAllBySfuCount(Path outputDir, List<MetricsSnapshot> snapshots)
            throws IOException {
        return writeAll(outputDir, snapshots);
    }

    private static void writeRaw(Path path, List<MetricsSnapshot> snapshots) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("algorithm,sigma_fs,sfu_count,sta_per_sfu,seed,retransmission_ratio,mismatch_ratio,"
                + "over_grant_ratio,under_grant_ratio,vo_p99_delay_ms,vi_p99_delay_ms,"
                + "be_p99_delay_ms,bk_p99_delay_ms,vo_avg_delay_ms,vi_avg_delay_ms,"
                + "be_avg_delay_ms,bk_avg_delay_ms,vo_jitter_ms,vi_jitter_ms,be_jitter_ms,bk_jitter_ms,"
                + "dru_usage_ratio,rru_only_usage,dru_only_usage,effective_throughput_mbps,"
                + "vo_throughput_mbps,vi_throughput_mbps,be_throughput_mbps,bk_throughput_mbps,"
                + "used_tone_ratio,scheduled_sta_ratio,average_queue_bits");
        snapshots.stream()
                .sorted(Comparator.comparing((MetricsSnapshot s) -> s.sigmaFsDb)
                        .thenComparingInt(s -> s.sfuCount)
                        .thenComparingInt(s -> s.staPerSfu)
                        .thenComparing(s -> s.algorithm.name())
                        .thenComparingInt(s -> s.seed))
                .forEach(snapshot -> lines.add(String.format(java.util.Locale.US,
                        "%s,%.3f,%d,%d,%d,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,"
                                + "%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,"
                                + "%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f",
                        snapshot.algorithm, snapshot.sigmaFsDb, snapshot.sfuCount, snapshot.staPerSfu, snapshot.seed,
                        snapshot.retransmissionRatio, snapshot.mismatchRatio, snapshot.overGrantRatio,
                        snapshot.underGrantRatio, snapshot.voP99DelayMs, snapshot.viP99DelayMs,
                        snapshot.beP99DelayMs, snapshot.bkP99DelayMs,
                        snapshot.voAverageDelayMs, snapshot.viAverageDelayMs,
                        snapshot.beAverageDelayMs, snapshot.bkAverageDelayMs,
                        snapshot.voJitterMs, snapshot.viJitterMs, snapshot.beJitterMs, snapshot.bkJitterMs,
                        snapshot.druUsageRatio, snapshot.rruOnlyUsageRatio, snapshot.druOnlyUsageRatio,
                        snapshot.effectiveThroughputMbps, snapshot.voThroughputMbps, snapshot.viThroughputMbps,
                        snapshot.beThroughputMbps, snapshot.bkThroughputMbps,
                        snapshot.usedToneRatio, snapshot.scheduledStaRatio, snapshot.averageQueueBits)));
        Files.write(path, lines, StandardCharsets.UTF_8);
    }

    private static void writeSummary(Path path, List<MetricsSummary> summaries) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add(MetricsSummary.csvHeader());
        summaries.forEach(summary -> lines.add(summary.toCsvRow()));
        Files.write(path, lines, StandardCharsets.UTF_8);
    }

    public static List<MetricsSummary> summarize(List<MetricsSnapshot> snapshots) {
        Map<String, List<MetricsSnapshot>> groups = new LinkedHashMap<>();
        snapshots.stream()
                .sorted(Comparator.comparing((MetricsSnapshot s) -> s.sigmaFsDb)
                        .thenComparingInt(s -> s.sfuCount)
                        .thenComparingInt(s -> s.staPerSfu)
                        .thenComparing(s -> s.algorithm.name()))
                .forEach(snapshot -> {
                    String key = snapshot.algorithm + "@" + snapshot.sigmaFsDb
                            + "@" + snapshot.sfuCount + "@" + snapshot.staPerSfu;
                    groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(snapshot);
                });
        List<MetricsSummary> summaries = new ArrayList<>();
        for (List<MetricsSnapshot> group : groups.values()) {
            summaries.add(MetricsSummary.from(group));
        }
        return summaries;
    }
}
