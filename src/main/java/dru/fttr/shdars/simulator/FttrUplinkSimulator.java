package dru.fttr.shdars.simulator;

import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.dba.PonMicroframeDba;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.AmpduTransceiver;
import dru.fttr.shdars.mac.AmpduTransceiver.WirelessCycleBatch;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.config.SchemePolicy.Radio;
import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.phy.RuForecast;
import dru.fttr.shdars.traffic.TrafficGenerator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** 每种映射只运行一遍空口。各授权策略独立维护光缓存，不能反向改变无线轨迹。 */
public final class FttrUplinkSimulator {
    public record SchemeResult(SchemePolicy policy, Map<String, Double> metrics) {}
    public record SeedRun(List<SchemeResult> schemeResults, double elapsedSeconds) {}

    private record OpticalArm(SchemePolicy policy, Mfu queues, PonMicroframeDba dba, MetricsLedger metrics) {}

    private static final class WirelessArm {
        final Radio mode;
        final Mfu queues;
        final MetricsLedger.Wireless metrics;
        final List<OpticalArm> optical = new ArrayList<>();
        WirelessCycleBatch pending;

        WirelessArm(Radio mode, Sta[][] rooms, SimulationConfig config) {
            this.mode = mode;
            queues = new Mfu(rooms);
            metrics = new MetricsLedger.Wireless(config);
        }

        void forward(long startUs, WirelessCycleBatch batch) {
            for (OpticalArm arm : optical) {
                arm.dba.serveCycle(startUs, arm.queues, pending, arm.metrics);
            }
            pending = batch;
        }
    }

    private FttrUplinkSimulator() {}

    public static SeedRun runSeed(SimulationConfig config, long seed) {
        return runSeed(config, seed, SchemePolicy.CONTROL);
    }

    public static SeedRun runSeed(SimulationConfig config, long seed, List<SchemePolicy> policies) {
        long t0 = System.nanoTime();
        Sta[][] rooms = IndoorTopology.createRooms(config, seed);
        ChannelTruth channel = new ChannelTruth(config, seed);
        ObssInterference obss = new ObssInterference(config, seed);
        TrafficGenerator traffic = new TrafficGenerator(config, rooms, seed);
        var model = new EesmSinrModel(config, rooms);
        var transceiver = new AmpduTransceiver(config, model, seed);
        boolean study = policies.stream().anyMatch(SchemePolicy.STUDY::contains);
        ChannelReport report = study ? new ChannelReport(config, seed) : null;
        RuForecast forecast = study ? new RuForecast(config, rooms, model) : null;

        Map<Radio, WirelessArm> arms = new EnumMap<>(Radio.class);
        for (SchemePolicy policy : policies) {
            var radio = arms.computeIfAbsent(policy.radio, mode -> new WirelessArm(mode, rooms, config));
            radio.optical.add(new OpticalArm(policy, new Mfu(rooms),
                    new PonMicroframeDba(config, policy), new MetricsLedger(config)));
        }

        // 保持后续背景流量，至少跟踪到窗口内最后一个包的截止期。
        int maxDeadline = Arrays.stream(AccessCategory.ORDER).mapToInt(ac -> ac.deadlineUs).max().orElseThrow();
        int followUp = 1 + (maxDeadline - 1) / config.wifiCycleUs();
        int horizon = Math.addExact(config.cycles(), followUp);
        for (int cycle = 0; cycle < horizon; cycle++) {
            if (study) {
                // 先冻结上一轮可见的输入。所有候选方案共用，不能读取本轮真值。
                report.observePrevious(cycle, channel, obss);
                forecast.update(cycle, report);
            }
            channel.advanceToCycle(cycle);
            obss.advanceToCycle(cycle);
            var arrivals = traffic.generateCycle(cycle);
            for (var radio : arms.values()) {
                radio.metrics.recordGeneratedPackets(arrivals);
                var batch = transceiver.executeCycle(radio.mode, radio.queues, forecast, channel.actualLinearGain(),
                        obss, cycle, radio.metrics);
                radio.queues.enqueueGeneratedPackets(arrivals);
                radio.forward((long) cycle * config.wifiCycleUs(), batch);
            }
        }

        List<SchemeResult> results = new ArrayList<>();
        for (var radio : arms.values()) {
            for (var arm : radio.optical) {
                arm.metrics.verifyCohort(radio.metrics, radio.queues, radio.pending, arm.queues);
                results.add(new SchemeResult(arm.policy, arm.metrics.snapshot(radio.metrics)));
            }
        }
        return new SeedRun(List.copyOf(results), (System.nanoTime() - t0) * 1e-9);
    }
}
