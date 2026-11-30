package dru.fttr.shdars.dba;

import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.mac.AmpduTransceiver;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * 125 us FTTR-PON 上行微帧三阶段动态带宽分配（DBA）执行器：
 * 阶段 1: 按优先级清算前期 DBRu 已确认光缓存积压；
 * 阶段 2: 拨付预授权独占 TDMA 时隙（未填满部分形成不可回收空转浪费，超出部分转入光积压）；
 * 阶段 3: 若微帧仍有剩余自由比特，尽力复用于已确认残余积压队列，并在帧末刷新 DBRu 账本。
 */
public final class PonMicroframeDba {
    public record FrameOutcome(
            long payloadBits,
            long idleWasteBits,
            long guardBits,
            long clippedBits,
            long spilloverBits) {}

    private final SimulationConfig config;
    private final SchemePolicy policy;
    private final long frameCapacityBits;
    private final long guardOverheadBits;
    private final double bitsPerUs;
    private final boolean[] sfuActive;
    private final int[] burstOrder;
    private final int[][] oldSlots;
    private final int[][] newSlots;
    private final int[][] requestedSlots;
    private long remainingFreeBits;
    private int activeBurstCount;

    public PonMicroframeDba(SimulationConfig config, SchemePolicy policy) {
        this.config = config;
        this.policy = policy;
        this.bitsPerUs = config.ponUpstreamGbps() * 1000.0;
        this.frameCapacityBits = (long) Math.floor(config.ponFrameUs() * bitsPerUs);
        this.guardOverheadBits = (long) Math.ceil(config.ponGuardUs() * bitsPerUs);
        int sfus = config.sfuCount();
        int acs = AccessCategory.ORDER.length;
        this.sfuActive = new boolean[sfus];
        this.burstOrder = new int[sfus];
        this.oldSlots = new int[sfus][acs];
        this.newSlots = new int[sfus][acs];
        this.requestedSlots = new int[sfus][acs];
    }

    public FrameOutcome stepMicroframe(
            long frameStartUs,
            Mfu mfu,
            AmpduTransceiver.WirelessCycleBatch arrivingBatch,
            MetricsLedger metrics) {
        if (arrivingBatch != null && arrivingBatch.targetPonFrameUs() != frameStartUs) {
            throw new IllegalArgumentException("Wireless batch target microframe mismatch");
        }
        if (arrivingBatch == null && mfu.totalOpticalBacklogPackets() == 0) {
            return new FrameOutcome(0L, 0L, 0L, 0L, 0L);
        }

        // BWmap slot allocation is frozen strictly BEFORE observing decoded wireless arrivals
        lockFrameBwmap(frameStartUs, mfu, arrivingBatch);

        if (arrivingBatch != null) {
            for (Sfu.DecodedArrival arrival : arrivingBatch.decodedArrivals()) {
                if (arrival.readyUs() > frameStartUs + 1e-9) {
                    throw new IllegalArgumentException("Causal violation: arrival ready after microframe start");
                }
                mfu.sfus[arrival.packet().sfuId()].freshQueue(arrival.packet().ac()).addLast(arrival);
            }
        }

        long payloadBits = 0L;
        long idleBits = 0L;
        long clippedBits = 0L;
        long spillBits = 0L;
        double currentTimeUs = frameStartUs;

        for (int b = 0; b < activeBurstCount; b++) {
            int s = burstOrder[b];
            Sfu sfu = mfu.sfus[s];
            currentTimeUs += guardOverheadBits / bitsPerUs;

            for (AccessCategory ac : AccessCategory.ORDER) {
                int a = ac.ordinal();
                int grantedOld = oldSlots[s][a];
                for (int k = 0; k < grantedOld; k++) {
                    currentTimeUs += ac.bits / bitsPerUs;
                    Sfu.DecodedArrival delivered = sfu.pollBacklog(ac);
                    metrics.recordPacketDelivered(delivered.packet(), currentTimeUs);
                }
                payloadBits += (long) grantedOld * ac.bits;

                ArrayDeque<Sfu.DecodedArrival> fresh = sfu.freshQueue(ac);
                int actualArrivals = fresh.size();
                int grantedNew = newSlots[s][a];
                int directSent = Math.min(actualArrivals, grantedNew);
                for (int k = 0; k < directSent; k++) {
                    currentTimeUs += ac.bits / bitsPerUs;
                    Sfu.DecodedArrival delivered = fresh.removeFirst();
                    metrics.recordPacketDelivered(delivered.packet(), currentTimeUs);
                }
                int unusedReserved = grantedNew - directSent;
                // Exclusive TDMA reservation cannot be reclaimed by other SFUs in the same microframe
                currentTimeUs += (double) unusedReserved * ac.bits / bitsPerUs;

                payloadBits += (long) directSent * ac.bits;
                idleBits += (long) unusedReserved * ac.bits;
                clippedBits += (long) (requestedSlots[s][a] - grantedNew) * ac.bits;
                spillBits += (long) (actualArrivals - directSent) * ac.bits;

                if (arrivingBatch != null) {
                    metrics.recordOpticalPregrant(
                            ac,
                            frameStartUs,
                            arrivingBatch.forecastsBySfuAc()[s][a],
                            requestedSlots[s][a],
                            grantedNew,
                            directSent,
                            actualArrivals);
                }
                sfu.addSpilloverToBacklog(ac);
            }
        }

        // Account for inactive SFUs that received 0 slots due to frame saturation or 0 request
        if (arrivingBatch != null) {
            for (int s = 0; s < mfu.sfus.length; s++) {
                if (sfuActive[s]) {
                    continue;
                }
                Sfu sfu = mfu.sfus[s];
                for (AccessCategory ac : AccessCategory.ORDER) {
                    int a = ac.ordinal();
                    int actualArrivals = sfu.freshQueue(ac).size();
                    clippedBits += (long) requestedSlots[s][a] * ac.bits;
                    spillBits += (long) actualArrivals * ac.bits;
                    metrics.recordOpticalPregrant(
                            ac,
                            frameStartUs,
                            arrivingBatch.forecastsBySfuAc()[s][a],
                            requestedSlots[s][a],
                            0,
                            0,
                            actualArrivals);
                    sfu.addSpilloverToBacklog(ac);
                }
            }
        }

        // Refresh DBRu ledger at end of microframe for next PON frame & MFU optical backpressure
        for (Sfu sfu : mfu.sfus) {
            sfu.refreshDbrLedger();
        }

        long totalGuardBits = (long) activeBurstCount * guardOverheadBits;
        if (payloadBits + idleBits + totalGuardBits > frameCapacityBits
                || currentTimeUs > frameStartUs + config.ponFrameUs() + 1e-6) {
            throw new IllegalStateException("PON microframe exceeded physical bit or time budget");
        }
        metrics.recordPonFrameBits(frameStartUs, payloadBits, idleBits, totalGuardBits, frameCapacityBits);
        return new FrameOutcome(payloadBits, idleBits, totalGuardBits, clippedBits, spillBits);
    }

    private void lockFrameBwmap(
            long frameStartUs,
            Mfu mfu,
            AmpduTransceiver.WirelessCycleBatch arrivingBatch) {
        int sfus = mfu.sfus.length;
        Arrays.fill(sfuActive, false);
        for (int s = 0; s < sfus; s++) {
            Arrays.fill(oldSlots[s], 0);
            Arrays.fill(newSlots[s], 0);
            Arrays.fill(requestedSlots[s], 0);
        }
        remainingFreeBits = frameCapacityBits;
        activeBurstCount = 0;

        long subIdx = (frameStartUs % config.wifiCycleUs()) / config.ponFrameUs();
        int rotation = Math.floorMod(subIdx + frameStartUs / config.wifiCycleUs(), sfus);

        // Stage 1 (Confirmed Backlog) & Stage 2 (Pre-Grant) strictly ordered by AC priority VO > VI > BE > BK
        for (AccessCategory ac : AccessCategory.ORDER) {
            int a = ac.ordinal();
            for (int offset = 0; offset < sfus; offset++) {
                int s = (rotation + offset) % sfus;
                int confirmed = mfu.sfus[s].confirmedBacklogPackets(ac);
                oldSlots[s][a] = reservePackets(s, ac, confirmed);
            }
            if (arrivingBatch != null) {
                // Pass 2a: Allocate high-probability unbiased mean slots fairly across all SFUs first
                // (prevents one SFU's speculative tail margin from crowding out another SFU's expected mean!)
                int[] baseReq = new int[sfus];
                for (int offset = 0; offset < sfus; offset++) {
                    int s = (rotation + offset) % sfus;
                    AmpduTransceiver.ArrivalForecast fc = arrivingBatch.forecastsBySfuAc()[s][a];
                    int totalReq = policy.preGrantMode.requestPackets(
                            ac,
                            fc.scheduledPackets(),
                            fc.meanPackets(),
                            fc.packetVariance(),
                            config.kappaScale());
                    requestedSlots[s][a] = totalReq;
                    int unbiasedMean = SchemePolicy.PreGrantMode.UNBIASED_MEAN.requestPackets(
                            ac, fc.scheduledPackets(), fc.meanPackets(), fc.packetVariance(), 0.0);
                    baseReq[s] = Math.min(totalReq, unbiasedMean);
                    newSlots[s][a] = reservePackets(s, ac, baseReq[s]);
                }
                // Pass 2b: Allocate remaining risk-quantile safety margin (+kappa * sigma) ahead of lower-priority ACs
                for (int offset = 0; offset < sfus; offset++) {
                    int s = (rotation + offset) % sfus;
                    int extraMargin = requestedSlots[s][a] - baseReq[s];
                    if (extraMargin > 0 && newSlots[s][a] == baseReq[s]) {
                        newSlots[s][a] += reservePackets(s, ac, extraMargin);
                    }
                }
            }
        }

        // Stage 3: Residual free capacity best-effort reuse for any unserved confirmed backlog on active SFUs
        if (remainingFreeBits > 0) {
            for (AccessCategory ac : AccessCategory.ORDER) {
                int a = ac.ordinal();
                for (int offset = 0; offset < sfus; offset++) {
                    int s = (rotation + offset) % sfus;
                    int residualConfirmed = mfu.sfus[s].confirmedBacklogPackets(ac) - oldSlots[s][a];
                    if (residualConfirmed > 0) {
                        oldSlots[s][a] += reservePackets(s, ac, residualConfirmed);
                    }
                }
            }
        }
    }

    private int reservePackets(int sfuIdx, AccessCategory ac, int packetDemand) {
        if (packetDemand <= 0) {
            return 0;
        }
        long guardNeeded = sfuActive[sfuIdx] ? 0L : guardOverheadBits;
        if (remainingFreeBits <= guardNeeded) {
            return 0;
        }
        int granted = (int) Math.min(packetDemand, (remainingFreeBits - guardNeeded) / ac.bits);
        if (granted > 0) {
            if (!sfuActive[sfuIdx]) {
                sfuActive[sfuIdx] = true;
                burstOrder[activeBurstCount++] = sfuIdx;
            }
            remainingFreeBits -= guardNeeded + (long) granted * ac.bits;
        }
        return granted;
    }
}
