package dru.fttr.shdars.dba;

import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SchemePolicy.PreGrantMode;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.AmpduTransceiver.ArrivalForecast;
import dru.fttr.shdars.mac.AmpduTransceiver.WirelessCycleBatch;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;
import static dru.fttr.shdars.entity.AccessCategory.BE;
import static dru.fttr.shdars.entity.AccessCategory.VI;
import static dru.fttr.shdars.entity.AccessCategory.VO;

public final class PonMicroframeDbaTest {
    private PonMicroframeDbaTest() {}

    public static void runAll() {
        verifyPreGrantModes();
        verifyFrozenSlotsAndConservation();
        verifyReportedBacklogPriority();
        verifyAcPriorityAndGuard();
        verifyCausalBoundary();
        verifyWholeCycle();
    }

    private static void verifyWholeCycle() {
        SimulationConfig cfg = scenario(0.1);
        var queues = new Mfu(new Sta[][]{{}, {}});
        var dba = new PonMicroframeDba(cfg, SchemePolicy.RRU_PLAN);
        var metrics = new MetricsLedger(cfg);
        ArrivalForecast[][] fc = emptyForecasts();
        fc[0][BE.ordinal()] = new ArrivalForecast(9, 9);
        var packets = LongStream.range(0, 9)
                .mapToObj(i -> arrival(i, 0, BE, 1908)).toList();
        var batch = new WirelessCycleBatch(2000, fc, packets);
        // 每帧容量 12500 bit，保护 200 bit，正好装一个 12000 bit 包。
        dba.serveCycle(2000, queues, batch, metrics);
        check(queues.totalOpticalBacklogPackets() == 1
                && queues.sfus[0].backlogQueue(BE).getFirst().packet().id() == 8,
                "one budget, eight microframes, FIFO residual");
        boolean rejected = false;
        try {
            dba.serveCycle(2000, queues, batch, metrics);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected && queues.totalOpticalBacklogPackets() == 1, "never replay a settled batch");
        dba.serveCycle(3000, queues, null, metrics);
        check(queues.totalOpticalBacklogPackets() == 0, "last packet crosses cycle boundary");
        var radio = new MetricsLedger.Wireless(cfg);
        radio.recordGeneratedPackets(packets.stream().map(Sfu.DecodedArrival::packet).toList());
        var m = metrics.snapshot(radio);
        near(714, m.get("optical_avg_us"), 1e-9, "guard and serialization delay");
        near(0, m.get("pon_budget_mismatch"), 0, "exact cycle budget");
        near(8.0/9, m.get("pon_sfu_grant_mismatch"), 1e-12, "first frame only");
        near(9.0 * BE.bits, m.get("requested_bits"), 0, "budget counted once");
    }

    private static void verifyPreGrantModes() {
        check(PreGrantMode.REPORT.requestPackets(2, 0.35) == 0, "REPORT waits for confirmed arrivals");
        check(PreGrantMode.PLAN.requestPackets(2, 0.35) == 2, "PLAN reserves the scheduled packets");
        check(PreGrantMode.PREDICT.requestPackets(1, 0.35) == 0, "round low predicted arrival down");
        check(PreGrantMode.PREDICT.requestPackets(1, 0.65) == 1, "round high predicted arrival up");

        SimulationConfig cfg = scenario(0.1);
        Mfu mfu = new Mfu(IndoorTopology.createRooms(cfg, 1));
        PonMicroframeDba dba = new PonMicroframeDba(cfg, SchemePolicy.DRU_REPORT);
        MetricsLedger metrics = new MetricsLedger(cfg);
        ArrivalForecast[][] fc = emptyForecasts();
        fc[0][BE.ordinal()] = new ArrivalForecast(1, 1.0);
        var batch = new WirelessCycleBatch(2000L, fc, List.of(arrival(1, 0, BE, 2000.0)));
        var first = dba.stepMicroframe(2000L, mfu, batch, metrics);
        check(first.payloadBits() == 0 && first.spilloverBits() == BE.bits && first.guardBits() == 0,
                "REPORT cannot use the free capacity of the arrival frame");
        var second = dba.stepMicroframe(2125L, mfu, null, metrics);
        check(second.payloadBits() == BE.bits && mfu.totalOpticalBacklogPackets() == 0,
                "REPORT can send the confirmed backlog in the following frame");
    }

    private static void verifyFrozenSlotsAndConservation() {
        // 25 000 bit 可容纳两个 BE 包与两个 400 bit 保护间隔，第三个请求被裁剪。
        SimulationConfig cfg = scenario(0.2);
        ArrivalForecast[][] fc = emptyForecasts();
        fc[0][BE.ordinal()] = new ArrivalForecast(1, 0.9);
        fc[1][BE.ordinal()] = new ArrivalForecast(2, 1.8);
        var a = arrival(1, 0, BE, 1908.0);
        var b = arrival(2, 1, BE, 1908.0);
        var c = arrival(3, 1, BE, 1908.0);
        for (var decoded : List.of(List.of(b, c), List.of(a, b, c))) {
            Mfu mfu = new Mfu(IndoorTopology.createRooms(cfg, 1));
            PonMicroframeDba dba = new PonMicroframeDba(cfg, SchemePolicy.DRU_PREDICT);
            MetricsLedger metrics = new MetricsLedger(cfg);
            var batch = new WirelessCycleBatch(2000L, fc, decoded);
            var first = dba.stepMicroframe(2000L, mfu, batch, metrics);
            long granted = first.payloadBits() + first.idleWasteBits();
            check(granted == 2L * BE.bits && first.guardBits() == 800,
                    "changing SFU 0 decoding cannot change either grant or burst count");
            check(granted + first.clippedBits() == 3L * BE.bits, "requested = granted + clipped");
            check(first.payloadBits() + first.spilloverBits() == (long) decoded.size() * BE.bits,
                    "arrived = directly served + deferred");
            check(first.spilloverBits() == BE.bits && mfu.sfus[1].confirmedBacklogPackets(BE) == 1,
                    "SFU 1 cannot reuse an empty SFU 0 slot");
            var next = dba.stepMicroframe(2125L, mfu, null, metrics);
            check(next.payloadBits() == BE.bits && next.guardBits() == 400 && next.idleWasteBits() == 0,
                    "only the deferred packet uses the next frame");
            check(mfu.totalOpticalBacklogPackets() == 0, "deferred packet served exactly once");
        }
    }

    private static void verifyReportedBacklogPriority() {
        // 每帧只容纳一个 BE 包。即使轮转从 SFU 0 开始，也必须先分配 SFU 1 的同类积压。
        SimulationConfig cfg = scenario(0.1);
        Mfu mfu = new Mfu(IndoorTopology.createRooms(cfg, 1));
        PonMicroframeDba dba = new PonMicroframeDba(cfg, SchemePolicy.RRU_PREDICT);
        MetricsLedger metrics = new MetricsLedger(cfg);
        ArrivalForecast[][] low = emptyForecasts();
        low[1][BE.ordinal()] = new ArrivalForecast(1, 0.2);
        var first = new WirelessCycleBatch(1875L, low, List.of(arrival(1, 1, BE, 1850.0)));
        var missed = dba.stepMicroframe(1875L, mfu, first, metrics);
        check(missed.spilloverBits() == BE.bits && missed.clippedBits() == 0,
                "zero request despite arrival is a prediction miss, not capacity clipping");

        ArrivalForecast[][] high = emptyForecasts();
        high[0][BE.ordinal()] = new ArrivalForecast(1, 0.9);
        var second = new WirelessCycleBatch(2000L, high, List.of(arrival(2, 0, BE, 1990.0)));
        var out = dba.stepMicroframe(2000L, mfu, second, metrics);
        check(out.payloadBits() == BE.bits && out.clippedBits() == BE.bits && out.spilloverBits() == BE.bits,
                "confirmed backlog consumes the only slot");
        check(mfu.sfus[1].confirmedBacklogPackets(BE) == 0 && mfu.sfus[0].confirmedBacklogPackets(BE) == 1,
                "zero-grant SFU still reports deferred arrivals");
    }

    private static void verifyAcPriorityAndGuard() {
        SimulationConfig cfg = scenario(0.1);
        Mfu mfu = new Mfu(IndoorTopology.createRooms(cfg, 1));
        PonMicroframeDba dba = new PonMicroframeDba(cfg, SchemePolicy.RRU_PLAN);
        ArrivalForecast[][] fc = emptyForecasts();
        fc[0][BE.ordinal()] = new ArrivalForecast(1, 1.0);
        fc[1][VO.ordinal()] = new ArrivalForecast(1, 1.0);
        fc[1][VI.ordinal()] = new ArrivalForecast(1, 1.0);
        var batch = new WirelessCycleBatch(2000L, fc, List.of(
                arrival(1, 0, BE, 1908.0), arrival(2, 1, VO, 1908.0), arrival(3, 1, VI, 1908.0)));
        var out = dba.stepMicroframe(2000L, mfu, batch, new MetricsLedger(cfg));
        check(out.payloadBits() == VO.bits + VI.bits && out.clippedBits() == BE.bits, "VO and VI precede BE");
        check(out.guardBits() == 200, "one guard per SFU even when several ACs transmit");
    }

    private static void verifyCausalBoundary() {
        SimulationConfig cfg = scenario(0.2);
        Mfu mfu = new Mfu(IndoorTopology.createRooms(cfg, 1));
        PonMicroframeDba dba = new PonMicroframeDba(cfg, SchemePolicy.DRU_PREDICT);
        ArrivalForecast[][] fc = emptyForecasts();
        fc[0][BE.ordinal()] = new ArrivalForecast(2, 1.8);
        var batch = new WirelessCycleBatch(2000L, fc, List.of(
                arrival(1, 0, BE, 1908.0), arrival(2, 0, BE, 2001.0)));
        boolean threw = false;
        try {
            dba.stepMicroframe(2000L, mfu, batch, new MetricsLedger(cfg));
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        check(threw && mfu.sfus[0].freshQueue(BE).isEmpty(), "reject the entire batch if any packet is late");
    }

    private static SimulationConfig scenario(double gbps) {
        return SimulationConfig.defaults().withHorizon(4, 0).withTopology(2, 4, 0.0).withPonAndLoad(gbps, 0.5);
    }

    private static Sfu.DecodedArrival arrival(long id, int sfu, AccessCategory ac, double readyUs) {
        Packet packet = new Packet(id, 4 * sfu + ac.ordinal(), sfu, ac, 1100L);
        return new Sfu.DecodedArrival(packet, readyUs);
    }

    private static ArrivalForecast[][] emptyForecasts() {
        ArrivalForecast[][] forecasts = new ArrivalForecast[2][AccessCategory.ORDER.length];
        for (ArrivalForecast[] row : forecasts) {
            Arrays.fill(row, ArrivalForecast.EMPTY);
        }
        return forecasts;
    }
}
