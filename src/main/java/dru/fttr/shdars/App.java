package dru.fttr.shdars;

import dru.fttr.shdars.channel15.Channel15;
import dru.fttr.shdars.config.ConfigLoader;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.simulator.ExperimentExporter;
import dru.fttr.shdars.simulator.FttrUplinkSimulator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 第三章仿真命令行入口与多核并行实验调度器。
 */
public final class App {
    private App() {}

    public static void main(String[] args) throws Exception {
        if (List.of(args).contains("--help")) {
            System.out.println("""
                    FTTR uplink: RU mapping and predictive grants
                    Options:
                      --config FILE           Base .properties file (default: configs/shdars-default.properties or packaged defaults)
                      --suite NAME            study (default) | channel15 | all | interference | strength | cesm | capacity | base
                      --phy-table FILE        channel15 calibration (default: <out>/csv/channel15_phy.csv)
                      --quick                 1200 cycles, 200 warmup, 5 seeds (default output: .codex-tmp/shdars-quick)
                      --cycles N --warmup N --seeds N --workers N
                      --out DIR               Experiment root directory (default: .codex-tmp/shdars-run; CSV in <DIR>/csv/)
                    """);
            return;
        }

        CliOptions opts = CliOptions.parse(args);
        SimulationConfig base = opts.configFile != null
                ? ConfigLoader.loadBaseConfig(opts.configFile)
                : SimulationConfig.defaults();
        base = base.withHorizon(opts.cycles == null ? base.cycles() : opts.cycles,
                opts.warmup == null ? base.warmupCycles() : opts.warmup);

        if ("channel15".equals(opts.suite)) {
            Path table = opts.table != null ? opts.table : opts.outDir.resolve("csv/channel15_phy.csv");
            Channel15.run(base, table, opts.outDir, opts.seeds, opts.workers);
            return;
        }
        if (opts.table != null) throw new IllegalArgumentException("--phy-table is for channel15 only");
        List<ConfigLoader.ScenarioPoint> points = ConfigLoader.buildSuite(opts.suite, base);
        var policies = opts.suite.equals("study") ? dru.fttr.shdars.config.SchemePolicy.STUDY
                : dru.fttr.shdars.config.SchemePolicy.CONTROL;
        int totalTasks = points.size() * opts.seeds;
        int workers = Math.min(totalTasks, opts.workers);

        long startWall = System.nanoTime();
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        List<ExperimentExporter.CompletedJob> completed = new ArrayList<>(totalTasks);

        try {
            ExecutorCompletionService<ExperimentExporter.CompletedJob> cs = new ExecutorCompletionService<>(pool);
            for (ConfigLoader.ScenarioPoint pt : points) {
                for (int seed = 1; seed <= opts.seeds; seed++) {
                    int s = seed;
                    cs.submit(() -> new ExperimentExporter.CompletedJob(
                            pt, s, FttrUplinkSimulator.runSeed(pt.config(), s, policies)));
                }
            }
            for (int i = 0; i < totalTasks; i++) {
                ExperimentExporter.CompletedJob done = cs.take().get();
                completed.add(done);
                if (i == 0 || (i + 1) % 10 == 0 || i + 1 == totalTasks) {
                    System.out.printf(Locale.ROOT,
                            "[%d/%d] %.1fs elapsed | %s/%s (seed %d)%n",
                            i + 1, totalTasks, (System.nanoTime() - startWall) * 1e-9,
                            done.point().suite(), done.point().name(), done.seed());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        completed.sort(Comparator
                .comparingInt((ExperimentExporter.CompletedJob j) -> points.indexOf(j.point()))
                .thenComparingInt(ExperimentExporter.CompletedJob::seed));

        double wallSec = (System.nanoTime() - startWall) * 1e-9;
        ExperimentExporter.exportAll(opts.outDir, points, completed, opts.seeds, workers, wallSec);
        System.out.println("Exported CSV & config snapshot to: " + opts.outDir.resolve("csv").toAbsolutePath().normalize());
    }

    private static final class CliOptions {
        Path configFile = defaultConfig();
        Path table;

        private static Path defaultConfig() {
            Path path = Path.of("configs", "shdars-default.properties");
            return java.nio.file.Files.exists(path) ? path : null;
        }

        String suite = "study";
        Integer cycles;
        Integer warmup;
        int seeds = 30;
        int workers = Math.min(8, Runtime.getRuntime().availableProcessors());
        Path outDir = Path.of(".codex-tmp", "shdars-run");

        static CliOptions parse(String[] args) {
            CliOptions o = new CliOptions();
            boolean quick = List.of(args).contains("--quick");
            if (quick) {
                o.cycles = 1_200;
                o.warmup = 200;
                o.seeds = 5;
                o.outDir = Path.of(".codex-tmp", "shdars-quick");
            }
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (arg.equals("--quick")) {
                    continue;
                }
                if (++i >= args.length) {
                    throw new IllegalArgumentException("Missing value for option: " + arg);
                }
                String val = args[i];
                switch (arg) {
                    case "--config" -> o.configFile = Path.of(val);
                    case "--phy-table" -> o.table = Path.of(val);
                    case "--suite" -> o.suite = val;
                    case "--cycles" -> o.cycles = Integer.parseInt(val);
                    case "--warmup" -> o.warmup = Integer.parseInt(val);
                    case "--seeds" -> o.seeds = Integer.parseInt(val);
                    case "--workers" -> o.workers = Integer.parseInt(val);
                    case "--out" -> o.outDir = Path.of(val);
                    default -> throw new IllegalArgumentException("Unknown CLI option: " + arg);
                }
            }
            if (o.seeds < 1 || o.workers < 1) {
                throw new IllegalArgumentException("seeds and workers must be >= 1");
            }
            return o;
        }
    }
}
