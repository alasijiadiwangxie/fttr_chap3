package dru.fttr.shdars.traffic;

import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;

import java.util.HashSet;
import java.util.Locale;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

/** 单独核对业务输入，不调用调度、译码或光侧队列。 */
public final class TrafficProcessTest {
    private TrafficProcessTest() {}

    public static void main(String[] args) {
        runAll();
    }

    public static void runAll() {
        var base = SimulationConfig.defaults().withTopology(2, 4, 0.5).withHorizon(4000, 0);
        var light = base.withPonAndLoad(10, 0.40);
        var heavy = base.withPonAndLoad(10, 0.80);
        verifyReplay(light, heavy);
        verifyRates(light);
        verifyRates(heavy);
    }

    private static void verifyReplay(SimulationConfig light, SimulationConfig heavy) {
        var rooms = IndoorTopology.createRooms(light, 31);
        var source = new TrafficGenerator(light, rooms, 31);
        var replay = new TrafficGenerator(light.withPonAndLoad(2.5, light.loadScale())
                .withFixedInterference(255, 12).withSigmaFsDb(8), rooms, 31);
        var changed = new TrafficGenerator(light, rooms, 32);
        var doubled = new TrafficGenerator(heavy, rooms, 31);
        var idle = new TrafficGenerator(light.withPonAndLoad(10, 0), rooms, 31);
        var ids = new HashSet<Long>();
        long[] last = new long[light.totalStations()];
        java.util.Arrays.fill(last, -1);
        boolean distinct = false;
        for (int t = 0; t < 512; t++) {
            var packets = source.generateCycle(t);
            check(packets.equals(replay.generateCycle(t)), "same-seed traffic independent of radio and PON");
            distinct |= !packets.equals(changed.generateCycle(t));
            check(idle.generateCycle(t).isEmpty(), "zero load disables all classes");
            check(packets.stream().filter(p -> p.ac() == AccessCategory.VO).toList().equals(
                    doubled.generateCycle(t).stream().filter(p -> p.ac() == AccessCategory.VO).toList()),
                    "positive load scaling preserves the voice trace");
            for (Packet p : packets) {
                int sta = p.staId();
                check(ids.add(p.id()), "packet ID unique across stations and cycles");
                check(p.sfuId() == sta / light.stasPerSfu()
                        && p.ac() == rooms[p.sfuId()][sta % light.stasPerSfu()].ac(),
                        "packet identifies its source room and class");
                check(p.generatedUs() / light.wifiCycleUs() == t && p.generatedUs() >= 0
                        && p.generatedUs() >= last[sta], "causal per-station timestamps");
                if (p.ac() == AccessCategory.VO && last[sta] >= 0) {
                    near(5000, p.generatedUs() - last[sta], 400, "voice period with two jitter endpoints");
                }
                last[sta] = p.generatedUs();
            }
        }
        check(distinct, "changing seed changes arrival trace");
        for (long time : last) check(time >= 0, "every station produced traffic");
    }

    private static void verifyRates(SimulationConfig cfg) {
        // 每个房间每类业务恰有一个终端。汇总 8 个种子，共 64 s 终端时间。
        int seeds = 8;
        long[] bits = new long[AccessCategory.ORDER.length];
        for (int seed = 1; seed <= seeds; seed++) {
            var generator = new TrafficGenerator(cfg, IndoorTopology.createRooms(cfg, seed), seed);
            for (int t = 0; t < cfg.cycles(); t++) {
                for (Packet p : generator.generateCycle(t)) bits[p.ac().ordinal()] += p.bits();
            }
        }
        double stationUs = (double) seeds * cfg.sfuCount() * cfg.cycles() * cfg.wifiCycleUs();
        for (var ac : AccessCategory.ORDER) {
            double observed = bits[ac.ordinal()] / stationUs;
            double expected = ac.offeredRateMbps * (ac == AccessCategory.VO ? 1 : cfg.loadScale());
            // BE 开关状态有时间相关性，允许比独立泊松计数更大的采样波动。
            double tolerance = switch (ac) {
                case VO -> 0.002;
                case BE -> 0.04;
                case VI, BK -> 0.025;
            };
            near(expected, observed, tolerance * expected, ac + " station rate (Mb/s)");
            System.out.printf(Locale.ROOT, "load %.2f %s: %.5f / %.5f Mb/s%n",
                    cfg.loadScale(), ac, observed, expected);
        }
    }
}
