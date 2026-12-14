package dru.fttr.shdars.mac;

import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.Ru242TonePlan;
import dru.fttr.shdars.phy.RuTree80MHz;
import dru.fttr.shdars.config.SchemePolicy.Radio;
import dru.fttr.shdars.phy.RuForecast;
import dru.fttr.shdars.scheduler.ShDarsScheduler;
import dru.fttr.shdars.simulator.MetricsLedger;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 按本轮计划先预测到达量，再抽样译码。成功包进入光侧，失败包留在原队首重试。 */
public final class AmpduTransceiver {
    public record ArrivalForecast(int scheduledPackets, double meanPackets) {
        public static final ArrivalForecast EMPTY = new ArrivalForecast(0, 0.0);

        ArrivalForecast accumulate(EesmSinrModel.CandidateLink link) {
            return new ArrivalForecast(scheduledPackets + link.scheduledPackets(), meanPackets + link.meanPackets());
        }
    }

    public record WirelessCycleBatch(long targetPonFrameUs, ArrivalForecast[][] forecastsBySfuAc,
                                     List<Sfu.DecodedArrival> decodedArrivals) {}

    private final SimulationConfig config;
    private final EesmSinrModel sinrModel;
    private final ShDarsScheduler scheduler;
    private final long seed;

    public AmpduTransceiver(SimulationConfig config, EesmSinrModel sinrModel, long seed) {
        this.config = config;
        this.sinrModel = sinrModel;
        this.scheduler = new ShDarsScheduler(config, sinrModel, seed);
        this.seed = seed;
    }

    public WirelessCycleBatch executeCycle(Radio mode, Mfu mfu, RuForecast forecast,
                                           double[][] actualGains, ObssInterference obss,
                                           int cycle, MetricsLedger.Wireless metrics) {
        long startUs = (long) cycle * config.wifiCycleUs();
        double readyUs = startUs + UlTbPpduTiming.ppduDecodeReadyOffsetUs(config);
        // 第 t 批无线数据和对它的预授权共同归属 t+1，不能因微帧较短而提前结算。
        long frameUs = startUs + config.wifiCycleUs();
        ArrivalForecast[][] forecasts = new ArrivalForecast[mfu.sfus.length][AccessCategory.ORDER.length];
        List<Sfu.DecodedArrival> arrivals = new ArrayList<>();

        for (Sfu sfu : mfu.sfus) {
            ArrivalForecast[] row = forecasts[sfu.sfuId];
            Arrays.fill(row, ArrivalForecast.EMPTY);
            var plan = scheduler.scheduleSfu(mode, sfu, cycle, forecast);
            if (forecast != null && !plan.assignments().isEmpty())
                metrics.recordLayout(startUs, plan.modeLayout());
            for (var assign : plan.assignments()) {
                int ac = sfu.stations[assign.localStaIndex()].ac().ordinal();
                row[ac] = row[ac].accumulate(assign.link());
            }
            for (var assign : plan.assignments()) {
                Sta.QueueState qs = sfu.staQueues[assign.localStaIndex()];
                Sta sta = qs.sta;
                double success = sinrModel.actualMpduSuccessProbability(
                        sta, assign.node(), assign.subblock(), actualGains[sta.id()], obss);
                int hit = 0;
                int offset = assign.subblock() * RuTree80MHz.TONE_GROUPS;
                int total = assign.node().groups().length;
                if (config.sinrMapping() == SimulationConfig.SinrMapping.RBIR) {
                    var tones = Ru242TonePlan.of(assign.node());
                    total = tones.node.size().dataTones;
                    for (int j = 0; j < 4; j++) {
                        if (obss.attenuationAt(sfu.sfuId, offset + j * ObssInterference.GROUPS_PER_20MHZ) < 1)
                            hit += tones.segmentWeight(j);
                    }
                } else {
                    for (int g : assign.node().groups()) {
                        if (obss.attenuationAt(sfu.sfuId, offset + g) < 1) hit++;
                    }
                }
                metrics.recordTransmission(startUs, sinrModel.txEnergyNj(sta), (double) hit / total);

                transmit(qs, assign.link().scheduledPackets(), success, startUs, readyUs, metrics, arrivals);
            }
        }
        return new WirelessCycleBatch(frameUs, forecasts, List.copyOf(arrivals));
    }

    /** 仅本次聚合的前 count 个包参与译码。重传包保留原顺序，排在本次未选中包之前。 */
    void transmit(Sta.QueueState qs, int count, double success, long startUs, double readyUs,
                  MetricsLedger.Wireless metrics, List<Sfu.DecodedArrival> arrivals) {
        transmit(config, seed, qs, count, success, startUs, readyUs, metrics, arrivals);
    }

    public static void transmit(SimulationConfig config, long seed, Sta.QueueState qs, int count,
                                double success, long startUs, double readyUs,
                                MetricsLedger.Wireless metrics, List<Sfu.DecodedArrival> arrivals) {
        if (count < 0 || count > qs.queue.size() || !(success >= 0 && success <= 1)
                || !Double.isFinite(readyUs) || readyUs < startUs)
            throw new IllegalArgumentException("invalid A-MPDU length, probability or time");
        List<Sta.PendingMpdu> retries = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            Sta.PendingMpdu pending = qs.queue.removeFirst();
            int attempt = ++pending.attempts;
            boolean decoded = CrnStream.decodeUniform(seed, pending.packet.id(), attempt) < success;
            metrics.recordAttempt(startUs, qs.sta.ac(), attempt, decoded);
            qs.recordDecodeOutcome(decoded);
            if (decoded) {
                arrivals.add(new Sfu.DecodedArrival(pending.packet, readyUs));
            } else if (attempt <= config.maxRetries()) {
                retries.add(pending);
            } else {
                metrics.recordRetryDrop(pending.packet);
            }
        }
        for (int k = retries.size() - 1; k >= 0; k--) qs.queue.addFirst(retries.get(k));
    }
}
