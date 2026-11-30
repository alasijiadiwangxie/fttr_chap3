package dru.fttr.shdars.mac;

import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;
import dru.fttr.shdars.scheduler.ShDarsScheduler;
import dru.fttr.shdars.simulator.MetricsLedger;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 空口 A-MPDU 聚合收发执行器：
 * 执行 MFU 下发的 UL TB PPDU 分配表，在真实多径衰落与邻区干扰下逐 MPDU 抽样译码，
 * 处理 BlockAck 选择性重传与超限丢弃，并输出面向 PON 侧的二阶到达预测与实际解码包批次。
 */
public final class AmpduTransceiver {
    public record ArrivalForecast(int scheduledPackets, double meanPackets, double packetVariance) {
        public static final ArrivalForecast EMPTY = new ArrivalForecast(0, 0.0, 0.0);

        public ArrivalForecast accumulate(EesmSinrModel.CandidateLink link) {
            return new ArrivalForecast(
                    scheduledPackets + link.scheduledPackets(),
                    meanPackets + link.meanPackets(),
                    packetVariance + link.packetVariance());
        }
    }

    public record WirelessCycleBatch(
            long targetPonFrameUs,
            ArrivalForecast[][] forecastsBySfuAc,
            List<Sfu.DecodedArrival> decodedArrivals) {}

    private final SimulationConfig config;
    private final EesmSinrModel sinrModel;
    private final ShDarsScheduler scheduler;
    private final long seed;

    public AmpduTransceiver(SimulationConfig config, EesmSinrModel sinrModel, long seed) {
        this.config = config;
        this.sinrModel = sinrModel;
        this.scheduler = new ShDarsScheduler(config, sinrModel);
        this.seed = seed;
    }

    public WirelessCycleBatch executeCycle(
            SchemePolicy policy,
            Mfu mfu,
            double[][] reportedGains,
            double[][] actualGains,
            ObssInterference obss,
            int cycle,
            long cycleStartUs,
            MetricsLedger metrics) {
        int sfuCount = mfu.sfus.length;
        ArrivalForecast[][] forecasts = new ArrivalForecast[sfuCount][AccessCategory.ORDER.length];
        List<Sfu.DecodedArrival> allArrivals = new ArrayList<>();

        RuTree80MHz.SubblockModeLayout pureRruRef = RuTree80MHz.SubblockModeLayout.pureRruDefault(config.subblockCount());
        long targetFrameUs = UlTbPpduTiming.firstEligiblePonFrameStartUs(
                cycleStartUs + UlTbPpduTiming.ppduDecodeReadyOffsetUs(config, pureRruRef),
                config.ponFrameUs());

        for (int s = 0; s < sfuCount; s++) {
            Arrays.fill(forecasts[s], ArrivalForecast.EMPTY);
            Sfu sfu = mfu.sfus[s];
            ShDarsScheduler.SfuSchedule plan = scheduler.scheduleSfu(
                    policy, sfu, reportedGains, cycle, cycleStartUs);
            if (plan.assignments().isEmpty()) {
                continue;
            }
            double readyUs = cycleStartUs + UlTbPpduTiming.ppduDecodeReadyOffsetUs(config, plan.modeLayout());
            if (UlTbPpduTiming.firstEligiblePonFrameStartUs(readyUs, config.ponFrameUs()) != targetFrameUs) {
                throw new IllegalStateException("All PPDU modes must align to the same target PON microframe");
            }
            metrics.recordModeSelection(plan.modeLayout(), cycleStartUs);

            for (ShDarsScheduler.StaAssignment assign : plan.assignments()) {
                Sta.QueueState qs = sfu.staQueues[assign.localStaIndex()];
                Sta sta = qs.sta;
                int acIdx = sta.ac().ordinal();
                forecasts[s][acIdx] = forecasts[s][acIdx].accumulate(assign.link());
                metrics.recordAllocationMode(assign.node().mode(), cycleStartUs);

                double actualPsucc = sinrModel.actualMpduSuccessProbability(
                        sta,
                        assign.node(),
                        assign.subblock(),
                        assign.link().mcs(),
                        actualGains[sta.id()],
                        obss);

                ArrayDeque<Sta.PendingMpdu> queue = qs.queue;
                int transmitCount = Math.min(assign.link().scheduledPackets(), queue.size());
                List<Sta.PendingMpdu> retryList = new ArrayList<>();

                for (int m = 0; m < transmitCount; m++) {
                    Sta.PendingMpdu pending = queue.removeFirst();
                    int attemptNo = ++pending.attempts;
                    boolean decoded = CrnStream.decodeUniform(seed, pending.packet.id(), attemptNo) < actualPsucc;
                    qs.recordDecodeOutcome(decoded);
                    metrics.recordWirelessAttempt(sta.ac(), cycleStartUs, decoded);

                    if (decoded) {
                        allArrivals.add(new Sfu.DecodedArrival(pending.packet, readyUs));
                    } else if (pending.attempts <= config.maxRetries()) {
                        retryList.add(pending);
                    } else {
                        metrics.recordRetryDrop(pending.packet);
                    }
                }
                for (int r = retryList.size() - 1; r >= 0; r--) {
                    queue.addFirst(retryList.get(r));
                }
            }
        }
        return new WirelessCycleBatch(targetFrameUs, forecasts, List.copyOf(allArrivals));
    }
}
