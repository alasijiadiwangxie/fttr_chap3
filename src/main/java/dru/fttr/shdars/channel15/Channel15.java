package dru.fttr.shdars.channel15;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.mac.UlTbPpduTiming;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

/** 信道参数对照单独运行，隔离旧场景中的拓扑、衰落和业务缩放。 */
public final class Channel15 {
    private Channel15() {}

    private record Job(int point, int seed, Map<Channel15Simulation.Scheme,Map<String,Double>> rows) {}

    static SimulationConfig configure(SimulationConfig base) {
        if (base.sfuCount() != 4 || base.stasPerSfu() != 8 || base.subblockCount() != 2
                || base.spatialStreams() != 2 || base.wifiCycleUs() != 1000 || base.maxRetries() != 6
                || base.ponFrameUs() != 125 || base.ponGuardUs() != 2 || base.ponUpstreamGbps() != 10)
            throw new IllegalArgumentException("channel15 requires the study topology, timing and retry limit");
        return base.withMcsRule(SimulationConfig.McsRule.FIXED_8).withSigmaFsDb(0)
                .withPacketBytes(CalibratedChannel.BYTES);
    }

    public static void run(SimulationConfig base, Path table, Path outDir, int seeds, int workers) throws Exception {
        SimulationConfig config = configure(base);
        List<CalibratedChannel> channels = CalibratedChannel.load(table);
        Path csv = Files.createDirectories(outDir.resolve("csv"));
        int total = channels.size() * seeds;
        Job[] results = new Job[total];
        long start = System.nanoTime();
        workers = Math.min(workers, total);
        var pool = Executors.newFixedThreadPool(workers);
        try {
            var service = new ExecutorCompletionService<Job>(pool);
            for (int i = 0; i < total; i++) {
                int point = i / seeds, seed = i % seeds + 1;
                service.submit(() -> new Job(point, seed,
                        new Channel15Simulation(config, seed, channels.get(point)).run()));
            }
            for (int n = 1; n <= total; n++) {
                Job job = service.take().get();
                results[job.point * seeds + job.seed - 1] = job;
                if (n == 1 || n % 10 == 0 || n == total)
                    System.out.printf(Locale.ROOT, "[%d/%d] %.1f s | %s seed %d%n", n, total,
                            (System.nanoTime() - start) * 1e-9, channels.get(job.point).point, job.seed);
            }
        } finally {
            pool.shutdownNow();
        }
        var keys = results[0].rows.get(Channel15Simulation.Scheme.BENCHMARK).keySet();
        try (var writer = Files.newBufferedWriter(csv.resolve("channel15_runs.csv"))) {
            writer.write("snr_db,drop_db,seed,scheme," + String.join(",", keys) + "\n");
            for (Job job : results) {
                var point = channels.get(job.point).point;
                for (var scheme : Channel15Simulation.Scheme.values()) {
                    var row = job.rows.get(scheme);
                    if (!row.keySet().equals(keys)) throw new IllegalStateException("inconsistent metrics");
                    writer.write(point.cleanSnrDb() + "," + point.obssDropDb() + "," + job.seed + "," + scheme);
                    for (String key : keys) writer.write("," + row.get(key));
                    writer.newLine();
                }
            }
        }
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(table)));
        Files.writeString(csv.resolve("channel15_config.json"), String.format(Locale.ROOT, """
                {
                  "suite": "channel15", "phy_table_sha256": "%s",
                  "seed_first": 1, "seeds": %d, "workers": %d, "elapsed_s": %.3f,
                  "cycles": %d, "warmup_cycles": %d, "followup_cycles": 250,
                  "wifi_cycle_us": 1000, "pon_frame_us": 125, "guard_us": 2, "pon_upstream_gbps": 10,
                  "sfu_count": 4, "sta_per_sfu": 8, "ac_order": %s, "poisson_mbps_per_sta": %s,
                  "packet_bytes": %s, "deadlines_us": %s, "max_retries": 6,
                  "subblock_mhz": 80, "subblock_count": 2, "segment_mhz": 20,
                  "interfered_segment_count": %d, "redraw_probability": %s, "masks": %s,
                  "clean_snr_db": [22,25,28], "obss_drop_db": [0,1,3,6,9],
                  "link": "calibrated LDPC, no path loss, fading or DRU gain",
                  "mcs": 8, "streams": 2, "data_symbols": %d, "ru_sizes": %s, "capacity_packets_by_ac_ru": %s,
                  "pairing": "same arrivals, SFU interference and packet-attempt random variates. HYBRID_PLAN replays HYBRID radio."
                }
                """, sha, seeds, workers, (System.nanoTime() - start) * 1e-9,
                config.cycles(), config.warmupCycles(),
                Arrays.stream(AccessCategory.ORDER).map(a -> "\"" + a + "\"").toList(),
                Arrays.toString(PoissonTraffic.MBPS), Arrays.toString(CalibratedChannel.BYTES),
                Arrays.stream(AccessCategory.ORDER).map(a -> a.deadlineUs).toList(),
                CalibratedChannel.HITS, CalibratedChannel.REDRAW, Arrays.toString(CalibratedChannel.MASKS),
                UlTbPpduTiming.availableDataSymbols(config), Arrays.toString(CalibratedChannel.SIZES),
                Arrays.deepToString(Channel15Simulation.capacities(config))));
    }
}
