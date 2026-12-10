package dru.fttr.shdars;

import dru.fttr.shdars.config.ConfigLoader;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.simulator.ExperimentExporter;
import dru.fttr.shdars.simulator.FttrUplinkSimulator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SH-DARS 命令行入口与多核并行实验调度器。
 */
public final class App {
    private App() {}

    public static void main(String[] args) throws Exception {
        if (List.of(args).contains("--help")) {
            System.out.println("""
                    SH-DARS Modular FTTR Uplink Simulator
                    Options:
                      --config FILE           Base .properties file (default: configs/shdars-default.properties if present)
                      --suite NAME            all | freq | csi_obss | edge_psd | scale_pon | ablation
                      --quick                 1200 cycles, 200 warmup, 5 seeds (default output: .codex-tmp/shdars-quick)
                      --cycles N --warmup N --seeds N --workers N
                      --out DIR               Experiment root directory (default: .codex-tmp/shdars-run; CSV in <DIR>/csv/)
                    """);
            return;
        }

        CliOptions opts = CliOptions.parse(args);
        SimulationConfig base = opts.configFile != null && Files.exists(opts.configFile)
                ? ConfigLoader.loadBaseConfig(opts.configFile)
                : SimulationConfig.defaults();
        if (opts.cycles > 0 && opts.warmup >= 0) {
            base = base.withHorizon(opts.cycles, opts.warmup);
        }

        List<ConfigLoader.ScenarioPoint> points = ConfigLoader.buildSuite(opts.suite, base);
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
                            pt, s, FttrUplinkSimulator.runSeed(pt.config(), s)));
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
        Path configFile = Path.of("configs", "shdars-default.properties");
        String suite = "all";
        int cycles = -1;
        int warmup = -1;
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
