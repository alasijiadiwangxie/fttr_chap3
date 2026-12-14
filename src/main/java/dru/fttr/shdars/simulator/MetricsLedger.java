package dru.fttr.shdars.simulator;

import dru.fttr.shdars.config.SchemePolicy.PreGrantMode;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.mac.AmpduTransceiver.WirelessCycleBatch;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.mac.AmpduTransceiver.ArrivalForecast;

import dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 空口按尝试时刻、授权按帧起点、交付时延和违约按生成时刻统计。 */
public final class MetricsLedger {
    private static final int ACS = AccessCategory.ORDER.length;

    /** 同种 RU 的所有光策略共享一份发送记录。 */
    public static final class Wireless {
        private final SimulationConfig config;
        private final long[] generated = new long[ACS];
        private final long[] dropped = new long[ACS];
        private final long[] attempts = new long[ACS];
        private final long[] failures = new long[ACS];
        private long retries;
        private long firstAttempts;
        private long firstFailures;

        public double firstFailureRatio() { return safeRatio(firstFailures, firstAttempts); }
        private final long[] layouts = new long[SubblockModeLayout.values().length];

        public void recordLayout(long startUs, SubblockModeLayout layout) {
            if (config.inWindow(startUs)) layouts[layout.ordinal()]++;
        }
        private double txEnergyNj;
        private long allocations;
        private double hitFraction;
        private double hitFractionSquared;

        public Wireless(SimulationConfig config) {
            this.config = config;
        }

        public void recordGeneratedPackets(Iterable<Packet> packets) {
            for (Packet p : packets) {
                if (config.inWindow(p.generatedUs())) generated[p.ac().ordinal()]++;
            }
        }

        public void recordTransmission(long startUs, double energyNj, double fraction) {
            if (!config.inWindow(startUs)) return;
            txEnergyNj += energyNj;
            allocations++;
            hitFraction += fraction;
            hitFractionSquared += fraction * fraction;
        }

        public void recordAttempt(long startUs, AccessCategory ac, int attempt, boolean decoded) {
            if (!config.inWindow(startUs)) return;
            attempts[ac.ordinal()]++;
            if (!decoded) failures[ac.ordinal()]++;
            if (attempt > 1) retries++;
            else {
                firstAttempts++;
                if (!decoded) firstFailures++;
            }
        }

        public void recordRetryDrop(Packet p) {
            if (config.inWindow(p.generatedUs())) dropped[p.ac().ordinal()]++;
        }
    }

    private final SimulationConfig config;
    private final DelayCollector[] delays = new DelayCollector[ACS];
    private final long[] onTime = new long[ACS];
    private final long[] deliveredBits = new long[ACS];
    private double opticalDelayUs;
    private double totalDelayUs;

    private long opportunities;
    private double signedError;
    private double squaredError;
    private long scheduledBits;
    private long actualBits;
    private long requestedBits;
    private long grantedBits;
    private long budgetErrorBits;
    private long budgetUnionBits;
    private long sfuGrantErrorBits;
    private long sfuGrantUnionBits;
    private long directBits;
    private long underRequestedBits;
    private long clippedArrivalBits;
    private long payloadBits;
    private long idleBits;
    private long guardBits;
    private long capacityBits;

    public MetricsLedger(SimulationConfig config) {
        this.config = config;
        Arrays.setAll(delays, i -> new DelayCollector());
    }

    public void recordPacketDelivered(Sfu.DecodedArrival arrival, double deliveredUs) {
        Packet p = arrival.packet();
        int a = p.ac().ordinal();
        // 帧尾恰好完成的包计入该帧，因此按完成时间使用左开右闭窗口。
        if (deliveredUs > config.measurementStartUs() && deliveredUs <= config.measurementEndUs()) {
            deliveredBits[a] += p.bits();
        }
        if (!config.inWindow(p.generatedUs())) return;
        double delayUs = deliveredUs - p.generatedUs();
        delays[a].add(delayUs);
        totalDelayUs += delayUs;
        opticalDelayUs += deliveredUs - arrival.readyUs();
        if (deliveredUs <= p.deadlineUs()) onTime[a]++;
    }

    public void recordOpticalPregrant(AccessCategory ac, long frameUs, PreGrantMode mode,
                                      ArrivalForecast forecast, int request, int grant, int direct, int actual) {
        if (!config.inWindow(frameUs)) return;
        int planned = forecast.scheduledPackets();
        if (actual > planned || grant > request || request > planned || direct != Math.min(grant, actual)) {
            throw new IllegalStateException("inconsistent scheduled, granted or received packets");
        }
        if (planned == 0) return;
        if (mode != PreGrantMode.REPORT) {
            double error = mode.estimate(planned, forecast.meanPackets()) - actual;
            signedError += error;
            squaredError += error * error;
            opportunities++;
        }
        long bits = config.packetBits(ac);
        scheduledBits += planned * bits;
        actualBits += actual * bits;
        requestedBits += request * bits;
        grantedBits += grant * bits;
        directBits += direct * bits;
        underRequestedBits += Math.max(0, actual - request) * bits;
        clippedArrivalBits += (Math.min(actual, request) - direct) * bits;
    }

    /** 每个 SFU 的每批新数据只结算一次。先合并各类业务，再逐 SFU、逐批取绝对值。 */
    public void recordSfuBudget(long frameUs, PreGrantMode mode, long budget, long firstGrant, long actual) {
        if (!config.inWindow(frameUs) || mode == PreGrantMode.REPORT) return;
        budgetErrorBits += Math.abs(budget - actual);
        budgetUnionBits += Math.max(budget, actual);
        sfuGrantErrorBits += Math.abs(firstGrant - actual);
        sfuGrantUnionBits += Math.max(firstGrant, actual);
    }

    public void recordPonFrameBits(long frameUs, long payload, long idle, long guard, long capacity) {
        if (!config.inWindow(frameUs)) return;
        payloadBits += payload;
        idleBits += idle;
        guardBits += guard;
        capacityBits += capacity;
    }

    /** 逐类清点窗口内生成、跟踪期结束时仍在真实队列或下一批途中的包。 */
    public void verifyCohort(Wireless wireless, Mfu radio, WirelessCycleBatch pending, Mfu optical) {
        long[] remaining = new long[ACS];
        for (Sfu room : radio.sfus) for (var queue : room.staQueues) {
            for (var item : queue.queue) countIfMeasured(remaining, item.packet);
        }
        for (var item : pending.decodedArrivals()) countIfMeasured(remaining, item.packet());
        for (Sfu room : optical.sfus) for (AccessCategory ac : AccessCategory.ORDER) {
            for (var item : room.backlogQueue(ac)) countIfMeasured(remaining, item.packet());
            for (var item : room.freshQueue(ac)) countIfMeasured(remaining, item.packet());
        }
        for (int a = 0; a < ACS; a++) {
            if (wireless.generated[a] != wireless.dropped[a] + delays[a].count + remaining[a])
                throw new IllegalStateException("packet balance failed: " + AccessCategory.ORDER[a]);
        }
    }

    private void countIfMeasured(long[] remaining, Packet packet) {
        if (config.inWindow(packet.generatedUs())) remaining[packet.ac().ordinal()]++;
    }

    public Map<String, Double> snapshot(Wireless wireless) {
        Map<String, Double> out = new LinkedHashMap<>();
        double windowUs = config.measurementEndUs() - config.measurementStartUs();
        long generated = 0, delivered = 0, timely = 0, drops = 0, totalAttempts = 0, failures = 0;
        long timelyBits = 0, offeredBits = 0;
        for (AccessCategory ac : AccessCategory.ORDER) {
            int i = ac.ordinal();
            String key = ac.name().toLowerCase(Locale.ROOT) + "_";
            long gen = wireless.generated[i];
            DelayCollector d = delays[i];
            generated += gen;
            offeredBits += gen * config.packetBits(ac);
            delivered += d.count;
            timely += onTime[i];
            timelyBits += onTime[i] * config.packetBits(ac);
            drops += wireless.dropped[i];
            totalAttempts += wireless.attempts[i];
            failures += wireless.failures[i];
            out.put(key + "generated", (double) gen);
            out.put(key + "delivered", (double) d.count);
            out.put(key + "retry_dropped", (double) wireless.dropped[i]);
            out.put(key + "deadline_violation", safeRatio(gen - onTime[i], gen));
            out.put(key + "avg_ms", d.meanMs());
            out.put(key + "p99_ms", d.percentileMs(0.99));
            out.put(key + "goodput_mbps", deliveredBits[i] / windowUs);
            out.put(key + "decode_failure_ratio", safeRatio(wireless.failures[i], wireless.attempts[i]));
        }
        if (grantedBits - directBits != idleBits || actualBits - directBits != underRequestedBits + clippedArrivalBits
                || Arrays.stream(deliveredBits).sum() != payloadBits || delivered + drops > generated) {
            throw new IllegalStateException("inconsistent packet or grant accounting");
        }
        double hitMean = safeRatio(wireless.hitFraction, wireless.allocations);
        out.put("hit_fraction_mean", hitMean);
        out.put("hit_fraction_variance", safeRatio(wireless.hitFractionSquared, wireless.allocations) - hitMean * hitMean);
        long decisions = Arrays.stream(wireless.layouts).sum();
        long hybrids = 0;
        for (var layout : SubblockModeLayout.values()) {
            long count = wireless.layouts[layout.ordinal()];
            if (layout.isHybrid()) hybrids += count;
            out.put("layout_" + layout.name().toLowerCase(Locale.ROOT), (double) count);
        }
        out.put("hybrid_share", safeRatio(hybrids, decisions));
        out.put("wireless_attempts", (double) totalAttempts);
        out.put("wireless_retries", (double) wireless.retries);
        out.put("wireless_failure_ratio", safeRatio(failures, totalAttempts));
        out.put("wireless_retrans_ratio", safeRatio(wireless.retries, totalAttempts));
        out.put("retry_drop_ratio", safeRatio(drops, generated));
        out.put("unresolved_ratio", safeRatio(generated - delivered - drops, generated));
        out.put("forecast_samples", (double) opportunities);
        out.put("forecast_bias_packets", safeRatio(signedError, opportunities));
        out.put("forecast_rmse_packets", Math.sqrt(safeRatio(squaredError, opportunities)));
        out.put("scheduled_bits", (double) scheduledBits);
        out.put("actual_arrival_bits", (double) actualBits);
        out.put("requested_bits", (double) requestedBits);
        out.put("granted_bits", (double) grantedBits);
        out.put("direct_bits", (double) directBits);
        out.put("pon_overgrant_waste_ratio", safeRatio(idleBits, grantedBits));
        out.put("pon_underrequest_ratio", safeRatio(underRequestedBits, actualBits));
        out.put("pon_clip_spill_ratio", safeRatio(clippedArrivalBits, actualBits));
        out.put("pon_undergrant_spill_ratio", safeRatio(actualBits - directBits, actualBits));
        out.put("pon_budget_error_bits", (double) budgetErrorBits);
        out.put("pon_budget_union_bits", (double) budgetUnionBits);
        out.put("pon_budget_mismatch", safeRatio(budgetErrorBits, budgetUnionBits));
        out.put("pon_sfu_grant_mismatch", safeRatio(sfuGrantErrorBits, sfuGrantUnionBits));
        out.put("pon_pregrant_mismatch", safeRatio(idleBits + actualBits - directBits, idleBits + actualBits));
        out.put("pon_effective_slot_efficiency", safeRatio(payloadBits, payloadBits + idleBits + guardBits));
        out.put("pon_line_utilization", safeRatio(payloadBits, capacityBits));
        out.put("optical_avg_us", safeRatio(opticalDelayUs, delivered));
        out.put("e2e_avg_ms", safeRatio(totalDelayUs, delivered) / 1000);
        out.put("deadline_violation", safeRatio(generated - timely, generated));
        out.put("offered_mbps", offeredBits / windowUs);
        out.put("total_goodput_mbps", payloadBits / windowUs);
        out.put("timely_goodput_mbps", timelyBits / windowUs);
        out.put("sta_tx_energy_mj", wireless.txEnergyNj / 1e6);
        out.put("sta_tx_nj_per_bit", safeRatio(wireless.txEnergyNj, payloadBits));
        return out;
    }

    private static double safeRatio(double num, double den) {
        return den == 0.0 ? Double.NaN : num / den;
    }

    private static final class DelayCollector {
        private double[] samplesUs = new double[256];
        private int count;
        private boolean sorted = true;

        void add(double delayUs) {
            if (count == samplesUs.length) {
                samplesUs = Arrays.copyOf(samplesUs, samplesUs.length * 2);
            }
            samplesUs[count++] = delayUs;
            sorted = false;
        }

        double meanMs() {
            if (count == 0) {
                return Double.NaN;
            }
            double sum = 0.0;
            for (int i = 0; i < count; i++) {
                sum += samplesUs[i];
            }
            return (sum / count) / 1000.0;
        }

        double percentileMs(double p) {
            if (count == 0) {
                return Double.NaN;
            }
            if (!sorted) {
                Arrays.sort(samplesUs, 0, count);
                sorted = true;
            }
            int idx = Math.max(0, Math.min(count - 1, (int) Math.ceil(p * count) - 1));
            return samplesUs[idx] / 1000.0;
        }
    }
}
