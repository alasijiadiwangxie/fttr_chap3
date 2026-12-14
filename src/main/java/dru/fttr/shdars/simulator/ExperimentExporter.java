package dru.fttr.shdars.simulator;

import dru.fttr.shdars.config.ConfigLoader;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.phy.EesmSinrModel;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 实验结果与 95% Student-t 置信区间导出器（遵循 AGENTS.md 约定输出至 <outDir>/csv/）。
 */
public final class ExperimentExporter {
    public record ConfidenceInterval(int n, double mean, double low, double high) {}
    public record CompletedJob(ConfigLoader.ScenarioPoint point, int seed, FttrUplinkSimulator.SeedRun run) {}
    private record PairedComparison(SchemePolicy base, SchemePolicy treatment) {}

    private static final List<PairedComparison> PAIRED_COMPARISONS = List.of(
            new PairedComparison(SchemePolicy.BENCHMARK, SchemePolicy.SH_DARS),
            new PairedComparison(SchemePolicy.BENCHMARK, SchemePolicy.RRU_AWARE),
            new PairedComparison(SchemePolicy.RRU_AWARE, SchemePolicy.DARS),
            new PairedComparison(SchemePolicy.RRU_AWARE, SchemePolicy.SH_DARS),
            new PairedComparison(SchemePolicy.DARS, SchemePolicy.SH_DARS),
            new PairedComparison(SchemePolicy.SH_DARS_RAW, SchemePolicy.SH_DARS),
            new PairedComparison(SchemePolicy.RRU_REPORT, SchemePolicy.DRU_REPORT),
            new PairedComparison(SchemePolicy.RRU_PLAN, SchemePolicy.DRU_PLAN),
            new PairedComparison(SchemePolicy.RRU_PREDICT, SchemePolicy.DRU_PREDICT),
            new PairedComparison(SchemePolicy.RRU_REPORT, SchemePolicy.RRU_PREDICT),
            new PairedComparison(SchemePolicy.RRU_PLAN, SchemePolicy.RRU_PREDICT),
            new PairedComparison(SchemePolicy.DRU_REPORT, SchemePolicy.DRU_PREDICT),
            new PairedComparison(SchemePolicy.DRU_PLAN, SchemePolicy.DRU_PREDICT));

    private static final double[] STUDENT_T_975 = {
        Double.NaN, 12.70620, 4.30265, 3.18245, 2.77645, 2.57058, 2.44691, 2.36462, 2.30600, 2.26216,
        2.22814, 2.20099, 2.17881, 2.16037, 2.14479, 2.13145, 2.11991, 2.10982, 2.10092, 2.09302,
        2.08596, 2.07961, 2.07387, 2.06866, 2.06390, 2.05954, 2.05553, 2.05183, 2.04841, 2.04523, 2.04227
    };

    private ExperimentExporter() {}

    public static void exportAll(
            Path experimentDir,
            List<ConfigLoader.ScenarioPoint> points,
            List<CompletedJob> jobs,
            int seeds,
            int workers,
            double wallSeconds) throws IOException {
        Path csvDir = experimentDir.resolve("csv");
        Files.createDirectories(csvDir);

        List<String> metricKeys = List.copyOf(jobs.get(0).run().schemeResults().get(0).metrics().keySet());

        try (BufferedWriter perSeed = Files.newBufferedWriter(csvDir.resolve("per_seed_results.csv"));
             BufferedWriter summary = Files.newBufferedWriter(csvDir.resolve("summary_ci95_results.csv"));
             BufferedWriter paired = Files.newBufferedWriter(csvDir.resolve("paired_ci95_results.csv"));
             BufferedWriter runtime = Files.newBufferedWriter(csvDir.resolve("job_runtime.csv"))) {

            perSeed.write("suite,scenario,sweep_param,sweep_value,seed,scheme," + String.join(",", metricKeys) + "\n");
            summary.write("suite,scenario,sweep_param,sweep_value,scheme,metric,n,mean,ci95_low,ci95_high\n");
            paired.write("suite,scenario,sweep_param,sweep_value,base,treatment,metric,n,mean_delta,ci95_low,ci95_high\n");
            runtime.write("suite,scenario,seed,seconds\n");

            for (CompletedJob job : jobs) {
                ConfigLoader.ScenarioPoint pt = job.point();
                runtime.write(pt.suite() + "," + pt.name() + "," + job.seed() + "," + fmt(job.run().elapsedSeconds()) + "\n");
                for (FttrUplinkSimulator.SchemeResult sr : job.run().schemeResults()) {
                    perSeed.write(pt.suite() + "," + pt.name() + "," + pt.sweepParam() + ","
                            + fmt(pt.sweepValue()) + "," + job.seed() + "," + sr.policy().name());
                    Map<String, Double> values = sr.metrics();
                    for (String k : metricKeys) {
                        perSeed.write("," + fmt(values.get(k)));
                    }
                    perSeed.newLine();
                }
            }

            for (ConfigLoader.ScenarioPoint pt : points) {
                List<CompletedJob> pointJobs = jobs.stream().filter(j -> j.point().equals(pt)).toList();
                writePointSummaries(summary, paired, pt, pointJobs, metricKeys);
            }
        }

        Files.writeString(csvDir.resolve("config_snapshot.json"), buildSnapshotJson(points, seeds, workers, wallSeconds, jobs.get(0).run().schemeResults()));
    }

    private static void writePointSummaries(
            BufferedWriter summary,
            BufferedWriter paired,
            ConfigLoader.ScenarioPoint pt,
            List<CompletedJob> jobs,
            List<String> metricKeys) throws IOException {
        String prefix = pt.suite() + "," + pt.name() + "," + pt.sweepParam() + "," + fmt(pt.sweepValue()) + ",";
        List<SchemePolicy> presentPolicies = jobs.get(0).run().schemeResults().stream()
                .map(FttrUplinkSimulator.SchemeResult::policy)
                .toList();

        for (String key : metricKeys) {
            for (SchemePolicy policy : presentPolicies) {
                double[] vals = jobs.stream().mapToDouble(j -> metricOf(j, policy, key)).toArray();
                ConfidenceInterval ci = computeCi95(vals);
                summary.write(prefix + policy.name() + "," + key + "," + formatCi(ci) + "\n");
            }
            for (PairedComparison cmp : PAIRED_COMPARISONS) {
                if (!presentPolicies.contains(cmp.base()) || !presentPolicies.contains(cmp.treatment())) {
                    continue;
                }
                double[] deltas = jobs.stream()
                        .mapToDouble(j -> metricOf(j, cmp.treatment(), key) - metricOf(j, cmp.base(), key))
                        .toArray();
                ConfidenceInterval ci = computeCi95(deltas);
                paired.write(prefix + cmp.base().name() + "," + cmp.treatment().name() + ","
                        + key + "," + formatCi(ci) + "\n");
            }
        }
    }

    private static double metricOf(CompletedJob job, SchemePolicy policy, String key) {
        for (FttrUplinkSimulator.SchemeResult sr : job.run().schemeResults()) {
            if (sr.policy() == policy) {
                Double val = sr.metrics().get(key);
                return val == null ? Double.NaN : val;
            }
        }
        return Double.NaN;
    }

    public static ConfidenceInterval computeCi95(double[] samples) {
        int n = 0;
        double mean = 0.0;
        double m2 = 0.0;
        for (double v : samples) {
            if (Double.isFinite(v)) {
                n++;
                double d = v - mean;
                mean += d / n;
                m2 += d * (v - mean);
            }
        }
        if (n == 0) {
            return new ConfidenceInterval(0, Double.NaN, Double.NaN, Double.NaN);
        }
        if (n == 1) {
            return new ConfidenceInterval(1, mean, Double.NaN, Double.NaN);
        }
        double halfWidth = studentCritical975(n - 1) * Math.sqrt(m2 / (n - 1) / n);
        return new ConfidenceInterval(n, mean, mean - halfWidth, mean + halfWidth);
    }

    private static double studentCritical975(int df) {
        if (df < STUDENT_T_975.length) {
            return STUDENT_T_975[df];
        }
        double z = 1.95996398454;
        double z2 = z * z;
        return z + z * (z2 + 1.0) / (4.0 * df)
                + z * (5.0 * z2 * z2 + 16.0 * z2 + 3.0) / (96.0 * df * df);
    }

    private static String formatCi(ConfidenceInterval ci) {
        return ci.n() + "," + fmt(ci.mean()) + "," + fmt(ci.low()) + "," + fmt(ci.high());
    }

    private static String fmt(Double v) {
        return (v != null && Double.isFinite(v)) ? Double.toString(v) : "";
    }

    private static String buildSnapshotJson(
            List<ConfigLoader.ScenarioPoint> points,
            int seeds,
            int workers,
            double wallSeconds, List<FttrUplinkSimulator.SchemeResult> schemes) {
        List<String> acItems = new ArrayList<>();
        for (AccessCategory ac : AccessCategory.ORDER) {
            acItems.add(String.format(Locale.ROOT,
                    "{\"ac\":\"%s\",\"bytes\":%d,\"deadline_us\":%d,\"offered_mbps\":%s}",
                    ac.name(), ac.bytes, ac.deadlineUs, ac.offeredRateMbps));
        }
        List<String> pointItems = new ArrayList<>();
        for (ConfigLoader.ScenarioPoint pt : points) {
            pointItems.add(String.format(Locale.ROOT,
                    "{\"suite\":\"%s\",\"scenario\":\"%s\",\"sweep_param\":\"%s\",\"sweep_value\":%s,\"config\":%s}",
                    pt.suite(), pt.name(), pt.sweepParam(), pt.sweepValue(), pt.config().toJsonObject()));
        }
        return String.format(Locale.ROOT,
                "{\n"
                        + "  \"model\": \"FTTR RU242 mapping and predictive optical grants\",\n"
                        + "  \"schemes\": [%s],\n"
                        + "  \"paired_seeds\": %d,\n"
                        + "  \"workers\": %d,\n"
                        + "  \"elapsed_wall_seconds\": %.3f,\n"
                        + "  \"reference_packet_bits\": 11664, \"target_per\": 0.10,\n"
                        + "  \"legacy_mcs_thresholds_db\": %s,\n"
                        + "  \"bits_per_data_tone\": %s,\n"
                        + "  \"legacy_eesm_beta\": %s,\n"
                        + "  \"access_categories\": [\n    %s\n  ],\n"
                        + "  \"scenarios\": [\n    %s\n  ]\n"
                        + "}\n",
                schemes.stream().map(p -> "\"" + p.policy().name() + "\"")
                        .collect(java.util.stream.Collectors.joining(", ")),
                seeds,
                workers,
                wallSeconds,
                Arrays.toString(EesmSinrModel.MCS_THRESHOLD_DB),
                Arrays.toString(EesmSinrModel.BITS_PER_DATA_TONE),
                Arrays.toString(EesmSinrModel.EESM_BETA),
                String.join(",\n    ", acItems),
                String.join(",\n    ", pointItems));
    }
}
