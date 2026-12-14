package dru.fttr.shdars.dba;

import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.dba.PonMicroframeDba.FrameOutcome;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.AmpduTransceiver.ArrivalForecast;
import dru.fttr.shdars.mac.AmpduTransceiver.WirelessCycleBatch;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;
import static dru.fttr.shdars.entity.AccessCategory.BE;
import static dru.fttr.shdars.entity.AccessCategory.VI;

/** 手工指定每批计划、预计及实到包数。光侧测试不依赖无线信道或随机拓扑。 */
public final class PonBudgetTest {
    private PonBudgetTest() {}

    public static void main(String[] args) {
        runAll();
        System.out.println("[PASS] deterministic PON budget, microframe and delay checks");
    }

    public static void runAll() {
        verifyForecastAndDelay();
        verifyFirstFrameClipping();
        verifyAggregation();
        verifyFullCycle();
        verifyEmptyAndReport();
    }

    private static void verifyForecastAndDelay() {
        Trial exact = new Trial(10, SchemePolicy.RRU_PREDICT);
        FrameOutcome full = exact.cycle(new Flow(0, BE, 100, 100, 100))[0];
        exact.mismatch(0, 0);
        check(full.payloadBits() == 1_200_000 && full.guardBits() == 20_000, "100 BE packets and one guard");
        // 10 Gb/s 下每包 1.2 μs。包在 0 时刻生成，在 1000 μs 到达，保护间隔 2 μs。
        near(62.6, exact.result().get("optical_avg_us"), 1e-9, "2 + 50.5 * 1.2 us");
        near(1.1208, exact.result().get("be_p99_ms"), 1e-12, "completion of packet 99");

        Trial over = new Trial(10, SchemePolicy.RRU_PREDICT);
        FrameOutcome sparse = over.cycle(new Flow(0, BE, 100, 100, 80))[0];
        over.mismatch(0.2, 0.2);
        check(sparse.payloadBits() == 80L * BE.bits && sparse.idleWasteBits() == 20L * BE.bits,
                "overestimate wastes exactly 20 slots");
        check(full.payloadBits() == sparse.payloadBits() + sparse.idleWasteBits()
                && full.guardBits() == sparse.guardBits(), "decoding cannot change the locked grant");

        Trial under = new Trial(10, SchemePolicy.RRU_PREDICT);
        FrameOutcome[] frames = under.cycle(new Flow(0, BE, 100, 80, 100));
        under.mismatch(0.2, 0.2);
        near(0.2, under.result().get("pon_underrequest_ratio"), 1e-12, "short request");
        check(frames[0].spilloverBits() == 20L * BE.bits && frames[0].clippedBits() == 0
                && frames[1].payloadBits() == 20L * BE.bits, "20 missed packets delivered on report");
    }

    private static void verifyFirstFrameClipping() {
        // 帧容量 976562 bit，保护 15625 bit，余 960937 bit 恰可容纳 80 个 BE 包。
        Trial trial = new Trial(7.8125, SchemePolicy.RRU_PREDICT);
        FrameOutcome[] frames = trial.cycle(new Flow(0, BE, 100, 100, 100));
        trial.mismatch(0, 0.2);
        check(frames[0].guardBits() == 15_625 && frames[0].payloadBits() == 960_000
                && frames[0].clippedBits() == 240_000 && frames[1].payloadBits() == 240_000,
                "perfect budget, capacity-limited first frame");
        near(0.2, trial.result().get("pon_clip_spill_ratio"), 1e-12, "capacity spill");
        near(0, trial.result().get("pon_underrequest_ratio"), 0, "no prediction shortfall");
    }

    private static void verifyAggregation() {
        Trial rooms = new Trial(20, SchemePolicy.RRU_PREDICT);
        rooms.cycle(new Flow(0, BE, 120, 120, 80), new Flow(1, BE, 120, 80, 120));
        rooms.mismatch(80.0 / 240, 80.0 / 240);

        // 同房间同批次，4 个 BE 与 5 个 VI 都是 48000 bit。分 AC 的专用授权仍有错配。
        Trial classes = new Trial(10, SchemePolicy.RRU_PREDICT);
        classes.cycle(new Flow(0, BE, 4, 4, 0), new Flow(0, VI, 5, 0, 5));
        classes.mismatch(0, 0);
        near(1, classes.result().get("pon_pregrant_mismatch"), 0, "AC grants are not interchangeable");

        // 跨批误差符号相反，先按批次取绝对值，再汇总比特，不能平均各批比率。
        Trial cycles = new Trial(10, SchemePolicy.RRU_PREDICT);
        cycles.cycle(new Flow(0, BE, 100, 100, 80));
        cycles.cycle(new Flow(0, BE, 40, 20, 40));
        cycles.mismatch(40.0 / 140, 40.0 / 140);
    }

    private static void verifyFullCycle() {
        // 1 Gb/s 每帧扣除保护后剩 123000 bit。每帧发 10 包，周期末尚余 5 包。
        Trial trial = new Trial(1, SchemePolicy.RRU_PREDICT);
        Flow demand = new Flow(0, BE, 85, 85, 85);
        FrameOutcome[] frames = trial.cycle(demand);
        for (FrameOutcome frame : frames) {
            check(frame.payloadBits() == 120_000 && frame.guardBits() == 2_000, "ten BE packets per frame");
        }
        check(trial.mfu.totalOpticalBacklogPackets() == 5, "residual backlog after eight frames");
        check(trial.cycle()[0].payloadBits() == 60_000, "old backlog served at the next cycle");
        near(85, trial.result().get("be_delivered"), 0, "each packet delivered once");
        trial.mismatch(0, 75.0 / 85);

        Trial whole = new Trial(1, SchemePolicy.RRU_PREDICT);
        whole.dba.serveCycle(1_000, whole.mfu, whole.batch(demand), whole.metrics);
        check(whole.mfu.totalOpticalBacklogPackets() == 5, "cycle API covers exactly eight frames");
        whole.dba.serveCycle(2_000, whole.mfu, null, whole.metrics);
        check(whole.result().equals(trial.result()), "cycle API matches all per-frame counters and delays");
    }

    private static void verifyEmptyAndReport() {
        Trial empty = new Trial(10, SchemePolicy.RRU_PREDICT);
        for (FrameOutcome frame : empty.cycle()) {
            check(frame.payloadBits() + frame.guardBits() + frame.idleWasteBits() == 0, "silent idle frame");
        }
        Map<String, Double> result = empty.result();
        check(Double.isNaN(result.get("pon_budget_mismatch")) && Double.isNaN(result.get("pon_sfu_grant_mismatch"))
                && Double.isNaN(result.get("optical_avg_us")), "undefined fractions and delay stay undefined");
        Trial report = new Trial(10, SchemePolicy.RRU_REPORT);
        FrameOutcome[] frames = report.cycle(new Flow(0, BE, 1, 1, 1));
        check(frames[0].payloadBits() == 0 && frames[1].payloadBits() == BE.bits, "REPORT waits one frame");
        check(Double.isNaN(report.result().get("pon_budget_mismatch")), "REPORT does not predict a budget");
        near(128.2, report.result().get("optical_avg_us"), 1e-9, "report wait, guard and transmission");
    }

    private record Flow(int sfu, AccessCategory ac, int planned, double predicted, int actual) {}

    private static final class Trial {
        final SimulationConfig config;
        final Mfu mfu;
        final PonMicroframeDba dba;
        final MetricsLedger metrics;
        final MetricsLedger.Wireless wireless;
        long startUs = 1_000;
        long packetId;

        Trial(double gbps, SchemePolicy policy) {
            config = SimulationConfig.defaults().withHorizon(4, 0).withTopology(2, 4, 0).withPonAndLoad(gbps, 0);
            check(config.wifiCycleUs() == 1_000 && config.ponFrameUs() == 125 && config.ponGuardUs() == 2,
                    "reference 1 ms cycle and 125 us frames with 2 us guard");
            Sta[][] rooms = new Sta[2][4];
            for (int s = 0; s < rooms.length; s++) {
                for (AccessCategory ac : AccessCategory.ORDER) {
                    int a = ac.ordinal();
                    rooms[s][a] = new Sta(4 * s + a, a, s, ac, 2, 60, false);
                }
            }
            mfu = new Mfu(rooms);
            dba = new PonMicroframeDba(config, policy);
            metrics = new MetricsLedger(config);
            wireless = new MetricsLedger.Wireless(config);
        }

        WirelessCycleBatch batch(Flow... flows) {
            ArrivalForecast[][] forecasts = new ArrivalForecast[2][4];
            for (ArrivalForecast[] row : forecasts) Arrays.fill(row, ArrivalForecast.EMPTY);
            var packets = new ArrayList<Packet>();
            var arrivals = new ArrayList<Sfu.DecodedArrival>();
            for (Flow f : flows) {
                int a = f.ac.ordinal();
                forecasts[f.sfu][a] = new ArrivalForecast(f.planned, f.predicted);
                for (int i = 0; i < f.planned; i++) {
                    Packet packet = new Packet(++packetId, 4 * f.sfu + a, f.sfu, f.ac, startUs - 1_000);
                    packets.add(packet);
                    if (i < f.actual) arrivals.add(new Sfu.DecodedArrival(packet, startUs));
                }
            }
            wireless.recordGeneratedPackets(packets);
            return new WirelessCycleBatch(startUs, forecasts, arrivals);
        }

        FrameOutcome[] cycle(Flow... flows) {
            var batch = batch(flows);
            long pending = backlogBits() + batch.decodedArrivals().stream().mapToLong(a -> a.packet().bits()).sum();
            long capacity = (long) (125_000 * config.ponUpstreamGbps());
            FrameOutcome[] frames = new FrameOutcome[8];
            for (int i = 0; i < frames.length; i++) {
                FrameOutcome frame = dba.stepMicroframe(startUs + 125L * i, mfu, i == 0 ? batch : null, metrics);
                check(frame.payloadBits() + frame.guardBits() + frame.idleWasteBits() <= capacity, "frame bit limit");
                pending -= frame.payloadBits();
                check(pending == backlogBits(), "queued + new arrivals = payload + backlog in frame " + i);
                frames[i] = frame;
            }
            startUs += 1_000;
            return frames;
        }

        private long backlogBits() {
            long bits = 0;
            for (Sfu sfu : mfu.sfus) {
                for (AccessCategory ac : AccessCategory.ORDER) {
                    check(sfu.freshQueue(ac).isEmpty(), "all unserved packets reported");
                    check(sfu.backlogQueue(ac).size() == sfu.confirmedBacklogPackets(ac), "reported queue size");
                    bits += (long) sfu.backlogQueue(ac).size() * ac.bits;
                }
            }
            return bits;
        }

        Map<String, Double> result() {
            return metrics.snapshot(wireless);
        }

        void mismatch(double budget, double granted) {
            Map<String, Double> out = result();
            near(budget, out.get("pon_budget_mismatch"), 1e-12, "SFU cycle budget mismatch");
            near(granted, out.get("pon_sfu_grant_mismatch"), 1e-12, "SFU first-frame grant mismatch");
        }
    }
}
