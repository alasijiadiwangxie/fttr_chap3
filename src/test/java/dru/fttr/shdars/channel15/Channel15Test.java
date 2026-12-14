package dru.fttr.shdars.channel15;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.Packet;

import java.util.Arrays;
import java.util.Map;

import static dru.fttr.shdars.TestSupport.*;
import static dru.fttr.shdars.channel15.CalibratedChannel.*;
import static dru.fttr.shdars.channel15.Channel15Simulation.Scheme.*;

public final class Channel15Test {
    private Channel15Test() {}

    public static void runAll() {
        SimulationConfig config = Channel15.configure(SimulationConfig.defaults().withHorizon(70, 12));
        check(Arrays.deepEquals(Channel15Simulation.capacities(config), new int[][] {
                {8, 17, 40, 80}, {3, 7, 16, 33}, {2, 5, 13, 26}, {4, 8, 20, 40}
        }), "57 data symbols, full packets only");
        traffic(config);
        masks();
        calibrationChecks();
        firstDecision(config.withHorizon(2, 1));
        replay(config);
    }

    private static void traffic(SimulationConfig config) {
        PoissonTraffic traffic = new PoissonTraffic(config, 4);
        int[] n = new int[32];
        for (int c = 0; c < 4000; c++) {
            long start = 1000L * c;
            for (Packet p : traffic.arrive(start)) {
                int id = p.staId();
                check(p.ac().ordinal() == id % 4 && p.sfuId() == id / 8, "room and service");
                check(p.generatedUs() >= start && p.generatedUs() < start + 1000, "causal arrival");
                check(p.bits() == BYTES[id % 4] * 8, "payload length");
                check(p.id() == (((long) id << 32) | n[id]++), "per-station sequence");
            }
        }
        for (int i = 0; i < n.length; i++) {
            double expected = 4e6 * PoissonTraffic.MBPS[i % 4] / (8 * BYTES[i % 4]);
            near(expected, n[i], 6 * Math.sqrt(expected), "Poisson arrivals");
        }
    }

    private static void masks() {
        check(MASKS.length == 70 && Arrays.stream(MASKS).distinct().count() == 70, "8 choose 4");
        State a = new State(1, 2), b = new State(1, 2);
        check(a.last() == MASKS.length, "first forecast has no observed mask");
        int changes = 0, samples = 200000;
        for (int i = 0; i < samples; i++) {
            int old = a.last(), actual = a.advance();
            check(actual == b.advance() && Integer.bitCount(MASKS[actual]) == 4, "same trace, four hits");
            if (old != actual) changes++;
        }
        near(0.2 * 69 / 70, (double) changes / samples, 0.004, "redraw may repeat");
        LocalTable t = new LocalTable();
        for (int i = 0; i < t.successes.length; i++) t.successes[i] = (i & 1) == 0 ? SAMPLES : 0;
        CalibratedChannel link = new CalibratedChannel(new Point(22, 3), t);
        for (int col : new int[]{0, 59, 60, 119}) {
            check(link.forecast(MASKS.length)[0][col] == SCALE / 2, "unconditional probability");
            int[] before = link.forecast(0)[2].clone();
            for (int s = 0; s < 70; s++) {
                boolean ok = (MASKS[s] & (col < 60 ? 1 : 16)) == 0;
                near(ok ? 1 : 0, link.success(s, 2, col), 0, "actual uses current local mask");
                near(ok ? .9 : .1, link.forecast(s)[2][col] / (double) SCALE, 1e-12, "conditional p");
            }
            check(Arrays.equals(before, link.forecast(0)[2]), "revealing truth cannot change a forecast");
        }
    }

    private static void calibrationChecks() {
        var point = new Point(22, 1);
        LocalTable data = new LocalTable();
        String[] valid = "22,1,242,500,DRU,0,2,0.875,0.25,250,2000".split(",");
        data.accept(valid, point);
        for (String line : new String[]{
                String.join(",", valid), "22,1,106,500,DRU,0,2,0.875,0.25,125,1000",
                "22,1,106,500,DRU,0,2,0.875,0.25,251,2000"
        }) {
            try {
                data.accept(line.split(","), point);
                throw new AssertionError("invalid, duplicate or holdout sample accepted");
            } catch (IllegalArgumentException expected) {
                // 校准表不能混入留出样本。
            }
        }
        try {
            new CalibratedChannel(point, data);
            throw new AssertionError("incomplete calibration accepted");
        } catch (IllegalArgumentException expected) {
            // 缺一个键也不能开始实验。
        }
    }

    // 构造有两个等价子块、按节点顺序先填第一块的 RU52的例子。上一轮可用的八个位置在翻转时全部失败。
    // 若偷看本轮信道，所有终端都能避开失败，此测试便会失败。
    private static void firstDecision(SimulationConfig config) {
        LocalTable data = new LocalTable();
        Arrays.fill(data.successes, 0);
        Arrays.fill(data.hit, 0);
        for (int ac = 0; ac < 4; ac++) {
            for (int slot = 0; slot < 16; slot++) for (int mask = 0; mask < 16; mask++)
                if ((mask & 1) == (slot & 1)) data.successes[(ac * 60 + slot) * 16 + mask] = SAMPLES;
        }
        var link = new CalibratedChannel(new Point(22, 3), data);
        int seed = 1;
        boolean[] flipped = new boolean[4];
        int failures = 0, attempts = 0;
        for (; seed <= 64; seed++) {
            for (int room = 0; room < 4; room++) {
                State trace = new State(seed, room);
                flipped[room] = ((MASKS[trace.advance()] ^ MASKS[trace.advance()]) & 1) != 0;
            }
            int[] count = new int[32];
            for (Packet p : new PoissonTraffic(config, seed).arrive(0)) count[p.staId()]++;
            attempts = failures = 0;
            int[] cap = {8, 3, 2, 4};
            for (int i = 0; i < 32; i++) {
                int sent = Math.min(count[i], cap[i % 4]);
                attempts += sent;
                if (flipped[i / 8]) failures += sent;
            }
            if (failures > 0 && failures < attempts) break;
        }
        check(seed <= 64, "need at least one changed mask and one stable mask");
        var row = new Channel15Simulation(config, seed, link).run().get(RRU_AWARE);
        near(attempts, row.get("wireless_attempts"), 0, "only prior arrivals are eligible");
        near((double) failures / attempts, row.get("wireless_failure_ratio"), 0, "forecast precedes truth");
    }

    private static void replay(SimulationConfig config) {
        for (int ok : new int[]{0, 1300, SAMPLES}) {
            LocalTable data = new LocalTable();
            Arrays.fill(data.successes, ok);
            Arrays.fill(data.hit, 0.5);
            var link = new CalibratedChannel(new Point(22, ok == SAMPLES ? 0 : 3), data);
            var results = new Channel15Simulation(config, 9, link).run();
            check(results.size() == 5, "all five schemes");
            Map<String,Double> h = results.get(HYBRID), plan = results.get(HYBRID_PLAN);
            for (String name : new String[]{"wireless_failure_ratio", "wireless_retries", "first_failure_ratio",
                    "scheduled_bits", "actual_arrival_bits", "queue_delta_bits", "hybrid_share", "retry_drop_ratio"})
                check(h.get(name).equals(plan.get(name)), "shared wireless batch: " + name);
            check(plan.get("requested_bits").equals(plan.get("scheduled_bits")), "plan requests full budget");
            if (ok == 0) {
                var blind = results.get(BENCHMARK);
                near(1, blind.get("wireless_failure_ratio"), 0, "blind cannot escape losses");
                check(blind.get("wireless_retries") > 0 && blind.get("retry_drop_ratio") > 0, "bounded retries");
                check(Double.isNaN(blind.get("e2e_avg_ms")), "no artificial zero delay");
                near(1, h.get("unresolved_ratio"), 0, "zero expected benefit, all queued");
            } else if (ok == SAMPLES) {
                for (var row : results.values()) {
                    near(0, row.get("hit_fraction_mean"), 0, "zero drop");
                    near(0, row.get("wireless_failure_ratio"), 0, "lossless channel");
                    near(0, row.get("unresolved_ratio"), 0, "cohort fully drained");
                    near(row.get("offered_mbps"), row.get("timely_goodput_mbps"), 1e-8, "goodput");
                }
                near(1, h.get("layout_tie_share"), 0, "no layout advantage");
                near(0, h.get("unique_mixed_share"), 0, "rotation only");
            } else {
                check(h.get("requested_bits") < plan.get("requested_bits"), "prediction affects grant only");
            }
        }
    }
}
