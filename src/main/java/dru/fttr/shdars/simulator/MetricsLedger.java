package dru.fttr.shdars.simulator;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.mac.AmpduTransceiver;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 端到端时延、可靠性违约率、无线重传率、模式演化与 PON 光预授权效率全维度指标统计账本。
 */
public final class MetricsLedger {
    private final SimulationConfig config;
    private final int[] generatedByAc = new int[AccessCategory.ORDER.length];
    private final int[] retryDroppedByAc = new int[AccessCategory.ORDER.length];
    private final int[] onTimeByAc = new int[AccessCategory.ORDER.length];
    private final long[] wirelessAttemptsByAc = new long[AccessCategory.ORDER.length];
    private final long[] wirelessFailuresByAc = new long[AccessCategory.ORDER.length];
    private final long[] deliveredWindowBitsByAc = new long[AccessCategory.ORDER.length];

    private long modePureRruCount;
    private long modeHybridCount;
    private long modePureDruCount;
    private long rruAllocations;
    private long druAllocations;

    private long ponPayloadBitsTotal;
    private long ponIdleWasteBitsTotal;
    private long ponGuardBitsTotal;
    private long ponAllocatedFrameBitsTotal;

    private final DelayCollector[] delaysByAc = new DelayCollector[AccessCategory.ORDER.length];
    private final OpticalPregrantTracker[] opticalByAc = new OpticalPregrantTracker[AccessCategory.ORDER.length];

    public MetricsLedger(SimulationConfig config) {
        this.config = config;
        Arrays.setAll(delaysByAc, i -> new DelayCollector());
        Arrays.setAll(opticalByAc, i -> new OpticalPregrantTracker());
    }

    public void recordGeneratedPackets(Iterable<Packet> packets) {
        for (Packet p : packets) {
            if (inWindow(p.generatedUs())) {
                generatedByAc[p.ac().ordinal()]++;
            }
        }
    }

    public void recordModeSelection(RuTree80MHz.SubblockModeLayout layout, long cycleStartUs) {
        if (!inWindow(cycleStartUs)) {
            return;
        }
        if (layout.isHybrid()) {
            modeHybridCount++;
        } else if (layout.usesDru()) {
            modePureDruCount++;
        } else {
            modePureRruCount++;
        }
    }

    public void recordAllocationMode(RuTree80MHz.RuMode mode, long cycleStartUs) {
        if (!inWindow(cycleStartUs)) {
            return;
        }
        if (mode == RuTree80MHz.RuMode.DRU) {
            druAllocations++;
        } else {
            rruAllocations++;
        }
    }

    public void recordWirelessAttempt(AccessCategory ac, long cycleStartUs, boolean success) {
        if (!inWindow(cycleStartUs)) {
            return;
        }
        int idx = ac.ordinal();
        wirelessAttemptsByAc[idx]++;
        if (!success) {
            wirelessFailuresByAc[idx]++;
        }
    }

    public void recordRetryDrop(Packet packet) {
        if (inWindow(packet.generatedUs())) {
            retryDroppedByAc[packet.ac().ordinal()]++;
        }
    }

    public void recordPacketDelivered(Packet packet, double deliveredTimeUs) {
        int idx = packet.ac().ordinal();
        if (inWindow(deliveredTimeUs)) {
            deliveredWindowBitsByAc[idx] += packet.bits();
        }
        if (inWindow(packet.generatedUs())) {
            double delayUs = deliveredTimeUs - packet.generatedUs();
            delaysByAc[idx].add(delayUs);
            if (deliveredTimeUs <= packet.deadlineUs()) {
                onTimeByAc[idx]++;
            }
        }
    }

    public void recordOpticalPregrant(
            AccessCategory ac,
            long frameStartUs,
            AmpduTransceiver.ArrivalForecast forecast,
            int requestedPackets,
            int reservedSlots,
            int directSentPackets,
            int actualArrivedPackets) {
        if (inWindow(frameStartUs) && forecast.scheduledPackets() > 0) {
            opticalByAc[ac.ordinal()].observe(
                    ac, forecast, requestedPackets, reservedSlots, directSentPackets, actualArrivedPackets);
        }
    }

    public void recordPonFrameBits(
            long frameStartUs,
            long payloadBits,
            long idleBits,
            long guardBits,
            long frameCapacityBits) {
        if (inWindow(frameStartUs)) {
            ponPayloadBitsTotal += payloadBits;
            ponIdleWasteBitsTotal += idleBits;
            ponGuardBitsTotal += guardBits;
            ponAllocatedFrameBitsTotal += (payloadBits + idleBits + guardBits);
        }
    }

    public Map<String, Double> snapshot() {
        Map<String, Double> out = new LinkedHashMap<>();
        double windowUs = config.measurementEndUs() - config.measurementStartUs();
        long totalModePlans = modePureRruCount + modeHybridCount + modePureDruCount;
        long totalAllocs = rruAllocations + druAllocations;

        out.put("mode_rru_only_ratio", safeRatio(modePureRruCount, totalModePlans));
        out.put("mode_hybrid_ratio", safeRatio(modeHybridCount, totalModePlans));
        out.put("mode_dru_only_ratio", safeRatio(modePureDruCount, totalModePlans));
        out.put("dru_allocation_ratio", safeRatio(druAllocations, totalAllocs));

        long totalAttempts = 0L;
        long totalFailures = 0L;
        double totalAbsMismatch = 0.0;
        double totalMismatchBase = 0.0;
        long totalReservedBits = 0L;
        long totalIdleBits = 0L;
        long totalArrivedBits = 0L;
        long totalSpillBits = 0L;
        double totalGoodputMbps = 0.0;

        for (AccessCategory ac : AccessCategory.ORDER) {
            int i = ac.ordinal();
            String pfx = ac.name().toLowerCase(Locale.ROOT) + "_";
            DelayCollector d = delaysByAc[i];
            OpticalPregrantTracker opt = opticalByAc[i];

            int gen = generatedByAc[i];
            int deliv = d.count;
            double goodput = deliveredWindowBitsByAc[i] / windowUs;
            totalGoodputMbps += goodput;

            totalAttempts += wirelessAttemptsByAc[i];
            totalFailures += wirelessFailuresByAc[i];
            totalAbsMismatch += opt.absErrorBits;
            totalMismatchBase += opt.mismatchDenomBits;
            totalReservedBits += opt.reservedBits;
            totalIdleBits += opt.idleBits;
            totalArrivedBits += opt.arrivedBits;
            totalSpillBits += opt.spillBits;

            out.put(pfx + "generated", (double) gen);
            out.put(pfx + "delivered", (double) deliv);
            out.put(pfx + "retry_dropped", (double) retryDroppedByAc[i]);
            out.put(pfx + "delivery_ratio", safeRatio(deliv, gen));
            out.put(pfx + "deadline_violation", safeRatio(gen - onTimeByAc[i], gen));
            out.put(pfx + "avg_ms", d.meanMs());
            out.put(pfx + "p95_ms", d.percentileMs(0.95));
            out.put(pfx + "p99_ms", d.percentileMs(0.99));
            out.put(pfx + "jitter_ms", d.stdMs());
            out.put(pfx + "goodput_mbps", goodput);
            out.put(pfx + "decode_failure_ratio", safeRatio(wirelessFailuresByAc[i], wirelessAttemptsByAc[i]));
            out.put(pfx + "pregrant_coverage", safeRatio(opt.coveredCount, opt.opportunities));
            out.put(pfx + "pregrant_mismatch", safeRatio(opt.absErrorBits, opt.mismatchDenomBits));
            out.put(pfx + "waste_ratio", safeRatio(opt.idleBits, opt.reservedBits));
            out.put(pfx + "spill_ratio", safeRatio(opt.spillBits, opt.arrivedBits));
            out.put(pfx + "capacity_clip_ratio", safeRatio(opt.clippedBits, opt.requestedBits));
            out.put(pfx + "forecast_bias_packets", safeRatio(opt.signedPacketError, opt.opportunities));
            out.put(pfx + "forecast_mse_packets2", safeRatio(opt.squaredPacketError, opt.opportunities));
            out.put(pfx + "forecast_variance_packets2", safeRatio(opt.predictedPacketVarSum, opt.opportunities));
        }

        out.put("wireless_retrans_ratio", safeRatio(totalFailures, totalAttempts));
        out.put("pon_pregrant_mismatch", safeRatio(totalAbsMismatch, totalMismatchBase));
        out.put("pon_overgrant_waste_ratio", safeRatio(totalIdleBits, totalReservedBits));
        out.put("pon_undergrant_spill_ratio", safeRatio(totalSpillBits, totalArrivedBits));
        out.put("pon_effective_slot_efficiency", safeRatio(ponPayloadBitsTotal, ponAllocatedFrameBitsTotal));
        out.put("pon_line_utilization", ponPayloadBitsTotal / (windowUs * config.ponUpstreamGbps() * 1000.0));
        out.put("total_goodput_mbps", totalGoodputMbps);
        return out;
    }

    private boolean inWindow(double timeUs) {
        return timeUs >= config.measurementStartUs() && timeUs < config.measurementEndUs();
    }

    private static double safeRatio(double num, double den) {
        return den == 0.0 ? Double.NaN : num / den;
    }

    private static final class OpticalPregrantTracker {
        long opportunities;
        long coveredCount;
        long requestedBits;
        long clippedBits;
        long reservedBits;
        long idleBits;
        long arrivedBits;
        long spillBits;
        double absErrorBits;
        double mismatchDenomBits;
        double signedPacketError;
        double squaredPacketError;
        double predictedPacketVarSum;

        void observe(
                AccessCategory ac,
                AmpduTransceiver.ArrivalForecast fc,
                int req,
                int slot,
                int sent,
                int actual) {
            opportunities++;
            if (actual <= req) {
                coveredCount++;
            }
            requestedBits += (long) req * ac.bits;
            clippedBits += (long) Math.max(0, req - slot) * ac.bits;
            reservedBits += (long) slot * ac.bits;
            idleBits += (long) Math.max(0, slot - sent) * ac.bits;
            arrivedBits += (long) actual * ac.bits;
            spillBits += (long) Math.max(0, actual - sent) * ac.bits;
            absErrorBits += (double) Math.abs(req - actual) * ac.bits;
            mismatchDenomBits += (double) Math.max(req, actual) * ac.bits;

            double meanErr = fc.meanPackets() - actual;
            signedPacketError += meanErr;
            squaredPacketError += meanErr * meanErr;
            predictedPacketVarSum += fc.packetVariance();
        }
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

        double stdMs() {
            if (count == 0) {
                return Double.NaN;
            }
            double meanUs = meanMs() * 1000.0;
            double sq = 0.0;
            for (int i = 0; i < count; i++) {
                double diff = samplesUs[i] - meanUs;
                sq += diff * diff;
            }
            return Math.sqrt(sq / count) / 1000.0;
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
