package dru.fttr.sim;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        CliOptions options = CliOptions.parse(args);
        SimConfig base = SimConfig.defaults()
                .withSfuCount(options.sfuCount)
                .withStaPerSfu(options.staPerSfu)
                .withCycles(options.cycles, options.warmupCycles)
                .withSeeds(options.seeds)
                .withTrafficLoadScale(options.loadScale);
        boolean multiExperiment = (options.runFrequencySweep ? 1 : 0)
                + (options.runStaSweep ? 1 : 0)
                + (options.runSfuSweep ? 1 : 0) > 1;
        if (options.runFrequencySweep) {
            Path frequencyDir = multiExperiment
                    ? options.outputDir.resolve("frequency_selectivity")
                    : options.outputDir;
            List<MetricsSnapshot> snapshots = runFrequencySweep(base, options.sigmaValues);
            List<MetricsSummary> summaries = ResultsWriter.writeAll(frequencyDir, snapshots);
            printSummaries("frequency_selectivity", frequencyDir, summaries);
        }
        if (options.runStaSweep) {
            Path staDir = multiExperiment
                    ? options.outputDir.resolve("sta_count")
                    : options.outputDir;
            List<MetricsSnapshot> snapshots = runStaCountSweep(base, options.staSigmaFsDb, options.staCounts);
            List<MetricsSummary> summaries = ResultsWriter.writeAllByStaCount(staDir, snapshots);
            printSummaries("sta_count", staDir, summaries);
        }
        if (options.runSfuSweep) {
            Path sfuDir = multiExperiment
                    ? options.outputDir.resolve("sfu_count")
                    : options.outputDir;
            List<MetricsSnapshot> snapshots = runSfuCountSweep(
                    base, options.sfuSigmaFsDb, options.sfuStaPerSfu, options.sfuCounts);
            List<MetricsSummary> summaries = ResultsWriter.writeAllBySfuCount(sfuDir, snapshots);
            printSummaries("sfu_count", sfuDir, summaries);
        }
    }

    private static List<MetricsSnapshot> runFrequencySweep(SimConfig base, double[] sigmaValues) {
        List<MetricsSnapshot> snapshots = new ArrayList<>();
        for (double sigma : sigmaValues) {
            SimConfig config = base.withSigmaFsDb(sigma);
            for (AlgorithmType algorithm : AlgorithmType.values()) {
                for (int seed = 1; seed <= config.seeds; seed++) {
                    MetricsSnapshot snapshot = new Simulator(config).run(algorithm, seed);
                    snapshots.add(snapshot);
                    System.out.printf(java.util.Locale.US,
                            "sigma=%.1f algorithm=%s seed=%d retrans=%.4f mismatch=%.4f vo99=%.3f vi99=%.3f dru=%.3f%n",
                            sigma, algorithm, seed, snapshot.retransmissionRatio, snapshot.mismatchRatio,
                            snapshot.voP99DelayMs, snapshot.viP99DelayMs, snapshot.druUsageRatio);
                }
            }
        }
        return snapshots;
    }

    private static List<MetricsSnapshot> runSfuCountSweep(
            SimConfig base,
            double sigmaFsDb,
            int staPerSfu,
            int[] sfuCounts) {
        List<MetricsSnapshot> snapshots = new ArrayList<>();
        for (int sfuCount : sfuCounts) {
            SimConfig config = base.withSigmaFsDb(sigmaFsDb).withStaPerSfu(staPerSfu).withSfuCount(sfuCount);
            for (AlgorithmType algorithm : AlgorithmType.values()) {
                for (int seed = 1; seed <= config.seeds; seed++) {
                    MetricsSnapshot snapshot = new Simulator(config).run(algorithm, seed);
                    snapshots.add(snapshot);
                    System.out.printf(java.util.Locale.US,
                            "sfu_count=%d sta_per_sfu=%d sigma=%.1f algorithm=%s seed=%d retrans=%.4f "
                                    + "vo99=%.3f vi99=%.3f be99=%.3f bk99=%.3f jitterVO=%.3f throughput=%.3f%n",
                            sfuCount, staPerSfu, sigmaFsDb, algorithm, seed, snapshot.retransmissionRatio,
                            snapshot.voP99DelayMs, snapshot.viP99DelayMs, snapshot.beP99DelayMs,
                            snapshot.bkP99DelayMs, snapshot.voJitterMs, snapshot.effectiveThroughputMbps);
                }
            }
        }
        return snapshots;
    }

    private static List<MetricsSnapshot> runStaCountSweep(SimConfig base, double sigmaFsDb, int[] staCounts) {
        List<MetricsSnapshot> snapshots = new ArrayList<>();
        for (int staPerSfu : staCounts) {
            SimConfig config = base.withSigmaFsDb(sigmaFsDb).withStaPerSfu(staPerSfu);
            for (AlgorithmType algorithm : AlgorithmType.values()) {
                for (int seed = 1; seed <= config.seeds; seed++) {
                    MetricsSnapshot snapshot = new Simulator(config).run(algorithm, seed);
                    snapshots.add(snapshot);
                    System.out.printf(java.util.Locale.US,
                            "sta_per_sfu=%d sigma=%.1f algorithm=%s seed=%d retrans=%.4f mismatch=%.4f vo99=%.3f vi99=%.3f dru=%.3f%n",
                            staPerSfu, sigmaFsDb, algorithm, seed, snapshot.retransmissionRatio,
                            snapshot.mismatchRatio, snapshot.voP99DelayMs, snapshot.viP99DelayMs,
                            snapshot.druUsageRatio);
                }
            }
        }
        return snapshots;
    }

    private static void printSummaries(String experiment, Path outputDir, List<MetricsSummary> summaries) {
        System.out.println("Wrote " + experiment + " results to " + outputDir.toAbsolutePath());
        System.out.println(MetricsSummary.csvHeader());
        for (MetricsSummary summary : summaries) {
            System.out.println(summary.toCsvRow());
        }
    }

    private static final class CliOptions {
        final Path outputDir;
        final int cycles;
        final int warmupCycles;
        final int seeds;
        final int sfuCount;
        final int staPerSfu;
        final double[] sigmaValues;
        final int[] staCounts;
        final int[] sfuCounts;
        final double staSigmaFsDb;
        final double sfuSigmaFsDb;
        final int sfuStaPerSfu;
        final double loadScale;
        final boolean runFrequencySweep;
        final boolean runStaSweep;
        final boolean runSfuSweep;

        private CliOptions(
                Path outputDir,
                int cycles,
                int warmupCycles,
                int seeds,
                int sfuCount,
                int staPerSfu,
                double[] sigmaValues,
                int[] staCounts,
                int[] sfuCounts,
                double staSigmaFsDb,
                double sfuSigmaFsDb,
                int sfuStaPerSfu,
                double loadScale,
                boolean runFrequencySweep,
                boolean runStaSweep,
                boolean runSfuSweep) {
            this.outputDir = outputDir;
            this.cycles = cycles;
            this.warmupCycles = warmupCycles;
            this.seeds = seeds;
            this.sfuCount = sfuCount;
            this.staPerSfu = staPerSfu;
            this.sigmaValues = sigmaValues;
            this.staCounts = staCounts;
            this.sfuCounts = sfuCounts;
            this.staSigmaFsDb = staSigmaFsDb;
            this.sfuSigmaFsDb = sfuSigmaFsDb;
            this.sfuStaPerSfu = sfuStaPerSfu;
            this.loadScale = loadScale;
            this.runFrequencySweep = runFrequencySweep;
            this.runStaSweep = runStaSweep;
            this.runSfuSweep = runSfuSweep;
        }

        static CliOptions parse(String[] args) {
            Path output = Paths.get("results");
            int cycles = 10_000;
            int warmup = 1_000;
            int seeds = 20;
            int sfuCount = 8;
            int staPerSfu = 8;
            double[] sigma = {0, 2, 4, 6, 8, 10};
            int[] staCounts = {4, 8, 12, 16, 20, 24};
            int[] sfuCounts = {4, 8, 12, 16, 20, 24};
            double staSigma = 8.0;
            double sfuSigma = 8.0;
            int sfuSta = 8;
            double loadScale = 1.0;
            boolean runFrequency = true;
            boolean runSta = true;
            boolean runSfu = true;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--out":
                        output = Paths.get(args[++i]);
                        break;
                    case "--cycles":
                        cycles = Integer.parseInt(args[++i]);
                        break;
                    case "--warmup":
                        warmup = Integer.parseInt(args[++i]);
                        break;
                    case "--seeds":
                        seeds = Integer.parseInt(args[++i]);
                        break;
                    case "--sfu-count":
                        sfuCount = Integer.parseInt(args[++i]);
                        break;
                    case "--sta-per-sfu":
                        staPerSfu = Integer.parseInt(args[++i]);
                        break;
                    case "--sigma":
                        sigma = parseSigma(args[++i]);
                        break;
                    case "--sta-counts":
                        staCounts = parseInts(args[++i]);
                        break;
                    case "--sfu-counts":
                        sfuCounts = parseInts(args[++i]);
                        break;
                    case "--sta-sigma":
                        staSigma = Double.parseDouble(args[++i]);
                        break;
                    case "--sfu-sigma":
                        sfuSigma = Double.parseDouble(args[++i]);
                        break;
                    case "--sfu-sta":
                        sfuSta = Integer.parseInt(args[++i]);
                        break;
                    case "--load-scale":
                        loadScale = Double.parseDouble(args[++i]);
                        break;
                    case "--experiment":
                        String experiment = args[++i];
                        runFrequency = "all".equals(experiment) || "frequency".equals(experiment);
                        runSta = "all".equals(experiment) || "sta".equals(experiment) || "new".equals(experiment);
                        runSfu = "all".equals(experiment) || "sfu".equals(experiment) || "new".equals(experiment);
                        if (!runFrequency && !runSta && !runSfu) {
                            throw new IllegalArgumentException("Unknown experiment: " + experiment);
                        }
                        break;
                    case "--quick":
                        cycles = 1_000;
                        warmup = 100;
                        seeds = 2;
                        sigma = new double[] {0, 4, 8};
                        staCounts = new int[] {4, 8, 12};
                        sfuCounts = new int[] {4, 8, 12};
                        break;
                    default:
                        throw new IllegalArgumentException("Unknown argument: " + args[i]);
                }
            }
            return new CliOptions(
                    output, cycles, warmup, seeds, sfuCount, staPerSfu, sigma, staCounts, sfuCounts,
                    staSigma, sfuSigma, sfuSta, loadScale, runFrequency, runSta, runSfu);
        }

        private static double[] parseSigma(String csv) {
            String[] parts = csv.split(",");
            double[] values = new double[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = Double.parseDouble(parts[i].trim());
            }
            return values;
        }

        private static int[] parseInts(String csv) {
            String[] parts = csv.split(",");
            int[] values = new int[parts.length];
            for (int i = 0; i < parts.length; i++) {
                values[i] = Integer.parseInt(parts[i].trim());
            }
            return values;
        }
    }
}
