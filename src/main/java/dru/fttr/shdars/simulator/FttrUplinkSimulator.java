package dru.fttr.shdars.simulator;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.dba.PonMicroframeDba;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.mac.AmpduTransceiver;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.traffic.TrafficGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 集中式 FTTR 光无线联合上行闭环仿真器：
 * 同一随机种子下，各对比方案共享严格一致的室内拓扑、流量到达序列、真实多径信道演化与邻区突发干扰，
 * 同时各自维护独立的空口队列、PON 微帧 DBA 与光侧缓存反压闭环状态。
 */
public final class FttrUplinkSimulator {
    public record SchemeResult(SchemePolicy policy, Map<String, Double> metrics) {}
    public record SeedRun(List<SchemeResult> schemeResults, double elapsedSeconds) {}

    private static final class ClosedLoopArm {
        final SchemePolicy policy;
        final Mfu mfu;
        final AmpduTransceiver transceiver;
        final PonMicroframeDba ponDba;
        final MetricsLedger metrics;
        AmpduTransceiver.WirelessCycleBatch pendingBatch;

        ClosedLoopArm(
                SimulationConfig config,
                SchemePolicy policy,
                Sta[][] rooms,
                EesmSinrModel sinrModel,
                long seed) {
            this.policy = policy;
            this.mfu = new Mfu(rooms);
            this.transceiver = new AmpduTransceiver(config, sinrModel, seed);
            this.ponDba = new PonMicroframeDba(config, policy);
            this.metrics = new MetricsLedger(config);
        }
    }

    private FttrUplinkSimulator() {}

    public static SeedRun runSeed(SimulationConfig config, long seed) {
        return runSeed(config, seed, List.of(SchemePolicy.ALL));
    }

    public static SeedRun runSeed(SimulationConfig config, long seed, List<SchemePolicy> policies) {
        long t0 = System.nanoTime();

        Sta[][] rooms = IndoorTopology.createRooms(config, seed);
        ChannelTruth channelTruth = new ChannelTruth(config, seed);
        ChannelReport channelReport = new ChannelReport(config, seed);
        ObssInterference obss = new ObssInterference(config, seed);
        EesmSinrModel sinrModel = new EesmSinrModel(config, rooms, channelReport, obss);
        TrafficGenerator trafficGen = new TrafficGenerator(config, rooms, seed);

        List<ClosedLoopArm> arms = new ArrayList<>(policies.size());
        for (SchemePolicy policy : policies) {
            arms.add(new ClosedLoopArm(config, policy, rooms, sinrModel, seed));
        }

        int drainCycles = AccessCategory.BK.deadlineUs / config.wifiCycleUs();
        int totalHorizonCycles = config.cycles() + drainCycles;

        for (int cycle = 0; cycle < totalHorizonCycles; cycle++) {
            long cycleStartUs = (long) cycle * config.wifiCycleUs();
            long cycleEndUs = cycleStartUs + config.wifiCycleUs();

            channelTruth.advanceToCycle(cycle);
            channelReport.observeCycle(cycle, channelTruth);
            obss.advanceToCycle(cycle);
            sinrModel.beginCycle(cycle);

            List<Packet> generatedPackets = trafficGen.generateCycle(cycle);
            double[][] reportedGains = channelReport.reportedLinearGain();
            double[][] actualGains = channelTruth.actualLinearGain();

            for (ClosedLoopArm arm : arms) {
                arm.metrics.recordGeneratedPackets(generatedPackets);

                // 1. Wireless UL TB PPDU scheduling & execution for packets queued before cycleStartUs
                AmpduTransceiver.WirelessCycleBatch nextBatch = arm.transceiver.executeCycle(
                        arm.policy,
                        arm.mfu,
                        reportedGains,
                        actualGains,
                        obss,
                        cycle,
                        cycleStartUs,
                        arm.metrics);

                // 2. Enqueue newly arrived packets during [cycleStartUs, cycleEndUs) and refresh end-of-cycle BSR
                arm.mfu.enqueueGeneratedPackets(generatedPackets);
                arm.mfu.updateAllBsrSnapshots(cycleEndUs);

                // 3. Advance the 8 x 125 us PON microframes within [cycleStartUs, cycleEndUs)
                for (int offsetUs = 0; offsetUs < config.wifiCycleUs(); offsetUs += config.ponFrameUs()) {
                    long frameStartUs = cycleStartUs + offsetUs;
                    AmpduTransceiver.WirelessCycleBatch ready = selectBatchForFrame(arm.pendingBatch, frameStartUs, nextBatch);
                    arm.ponDba.stepMicroframe(frameStartUs, arm.mfu, ready, arm.metrics);
                }

                // If nextBatch targets cycleEndUs (e.g. 908 us -> 1000 us), carry over to next cycle's first microframe
                arm.pendingBatch = (nextBatch.targetPonFrameUs() >= cycleEndUs) ? nextBatch : null;
            }
        }

        double elapsedSeconds = (System.nanoTime() - t0) * 1e-9;
        List<SchemeResult> results = new ArrayList<>(arms.size());
        for (ClosedLoopArm arm : arms) {
            results.add(new SchemeResult(arm.policy, arm.metrics.snapshot()));
        }
        return new SeedRun(List.copyOf(results), elapsedSeconds);
    }

    private static AmpduTransceiver.WirelessCycleBatch selectBatchForFrame(
            AmpduTransceiver.WirelessCycleBatch previousCarryBatch,
            long frameStartUs,
            AmpduTransceiver.WirelessCycleBatch currentCycleBatch) {
        if (previousCarryBatch != null && previousCarryBatch.targetPonFrameUs() == frameStartUs) {
            return previousCarryBatch;
        }
        if (currentCycleBatch != null && currentCycleBatch.targetPonFrameUs() == frameStartUs) {
            return currentCycleBatch;
        }
        return null;
    }
}
