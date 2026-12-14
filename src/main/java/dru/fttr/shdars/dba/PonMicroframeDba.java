package dru.fttr.shdars.dba;

import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.mac.AmpduTransceiver.ArrivalForecast;
import dru.fttr.shdars.mac.AmpduTransceiver.WirelessCycleBatch;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * FTTR-PON 上行微帧分配。每个 AC 先服务已上报积压，再为本批次预留独占时隙。
 * 未用时隙保持空闲，未发出的新到达在帧末上报，下一微帧起参与分配。
 */
public final class PonMicroframeDba {
    public record FrameOutcome(
            long payloadBits,
            long idleWasteBits,
            long guardBits,
            long clippedBits,
            long spilloverBits) {}

    private final SimulationConfig config;
    private final SchemePolicy.PreGrantMode preGrantMode;
    private final long frameCapacityBits;
    private final long guardOverheadBits;
    private final double bitsPerUs;
    private final boolean[] sfuActive;
    private final int[] serviceOrder;
    private final int[][] oldSlots;
    private final int[][] newSlots;
    private final int[][] requestedSlots;
    private long remainingFreeBits;
    private long lastFrameUs = -1;
    private int activeBurstCount;

    public PonMicroframeDba(SimulationConfig config, SchemePolicy policy) {
        this(config, policy.preGrantMode);
    }

    public PonMicroframeDba(SimulationConfig config, SchemePolicy.PreGrantMode mode) {
        this.config = config;
        this.preGrantMode = mode;
        this.bitsPerUs = config.ponUpstreamGbps() * 1000.0;
        this.frameCapacityBits = (long) Math.floor(config.ponFrameUs() * bitsPerUs);
        this.guardOverheadBits = (long) Math.ceil(config.ponGuardUs() * bitsPerUs);
        int sfus = config.sfuCount();
        int acs = AccessCategory.ORDER.length;
        this.sfuActive = new boolean[sfus];
        this.serviceOrder = new int[sfus];
        this.oldSlots = new int[sfus][acs];
        this.newSlots = new int[sfus][acs];
        this.requestedSlots = new int[sfus][acs];
    }

    /** 批次 t 的预算供 t+1 使用。先兑现首帧授权，剩余需求由帧末已确认的实际积压取代，避免二次预留。 */
    public void serveCycle(long startUs, Mfu mfu, WirelessCycleBatch batch, MetricsLedger metrics) {
        if (startUs < 0 || startUs % config.wifiCycleUs() != 0
                || (batch != null && batch.targetPonFrameUs() != startUs)) {
            throw new IllegalArgumentException("PON cycle and batch must start at the same Wi-Fi boundary");
        }
        for (int offset = 0; offset < config.wifiCycleUs(); offset += config.ponFrameUs()) {
            stepMicroframe(startUs + offset, mfu, offset == 0 ? batch : null, metrics);
        }
    }

    public FrameOutcome stepMicroframe(
            long frameStartUs,
            Mfu mfu,
            WirelessCycleBatch arrivingBatch,
            MetricsLedger metrics) {
        if (frameStartUs <= lastFrameUs || frameStartUs % config.ponFrameUs() != 0
                || (arrivingBatch != null && arrivingBatch.targetPonFrameUs() != frameStartUs)) {
            throw new IllegalArgumentException("Wireless batch target microframe mismatch");
        }
        if (arrivingBatch == null && mfu.totalOpticalBacklogPackets() == 0) {
            lastFrameUs = frameStartUs;
            metrics.recordPonFrameBits(frameStartUs, 0, 0, 0, frameCapacityBits);
            return new FrameOutcome(0L, 0L, 0L, 0L, 0L);
        }

        // 锁定 BWmap 时仅能取得已确认积压和调度阶段的到达预测。
        ArrivalForecast[][] forecasts = arrivingBatch == null ? null : arrivingBatch.forecastsBySfuAc();
        lockFrameBwmap(frameStartUs, mfu, forecasts);

        if (arrivingBatch != null) {
            for (Sfu.DecodedArrival arrival : arrivingBatch.decodedArrivals()) {
                if (arrival.packet().bits() != config.packetBits(arrival.packet().ac()))
                    throw new IllegalArgumentException("wireless / optical payload length mismatch");
                if (!Double.isFinite(arrival.readyUs()) || arrival.readyUs() > frameStartUs + 1e-9
                        || arrival.readyUs() < arrival.packet().generatedUs()) {
                    throw new IllegalArgumentException("Causal violation: arrival ready after microframe start");
                }
            }
            for (Sfu.DecodedArrival arrival : arrivingBatch.decodedArrivals()) {
                mfu.sfus[arrival.packet().sfuId()].freshQueue(arrival.packet().ac()).addLast(arrival);
            }
        }

        long payloadBits = 0L;
        long idleBits = 0L;
        long clippedBits = 0L;
        long spillBits = 0L;
        long occupiedBits = 0L;

        // 先按授权顺序传输。零授权的 SFU 同样需要统计裁剪和转入积压的包。
        for (int s : serviceOrder) {
            Sfu sfu = mfu.sfus[s];
            long budget = 0, firstGrant = 0, actual = 0;
            int before = sfu.totalBacklogPackets();
            int received = 0, forwarded = 0;
            if (sfuActive[s]) {
                occupiedBits += guardOverheadBits;
            }

            for (AccessCategory ac : AccessCategory.ORDER) {
                int a = ac.ordinal();
                int bits = config.packetBits(ac);
                int grantedOld = oldSlots[s][a];
                for (int k = 0; k < grantedOld; k++) {
                    occupiedBits += bits;
                    metrics.recordPacketDelivered(sfu.pollBacklog(ac), frameStartUs + occupiedBits / bitsPerUs);
                }
                payloadBits += (long) grantedOld * bits;

                ArrayDeque<Sfu.DecodedArrival> fresh = sfu.freshQueue(ac);
                int actualArrivals = fresh.size();
                int grantedNew = newSlots[s][a];
                int directSent = Math.min(actualArrivals, grantedNew);
                for (int k = 0; k < directSent; k++) {
                    occupiedBits += bits;
                    metrics.recordPacketDelivered(fresh.removeFirst(), frameStartUs + occupiedBits / bitsPerUs);
                }
                received += actualArrivals;
                forwarded += grantedOld + directSent;
                int unusedReserved = grantedNew - directSent;
                occupiedBits += (long) unusedReserved * bits;

                payloadBits += (long) directSent * bits;
                idleBits += (long) unusedReserved * bits;
                clippedBits += (long) (requestedSlots[s][a] - grantedNew) * bits;
                spillBits += (long) (actualArrivals - directSent) * bits;

                if (forecasts != null) {
                    budget += (long) requestedSlots[s][a] * bits;
                    firstGrant += (long) grantedNew * bits;
                    actual += (long) actualArrivals * bits;
                    metrics.recordOpticalPregrant(
                            ac,
                            frameStartUs,
                            preGrantMode,
                            forecasts[s][a],
                            requestedSlots[s][a],
                            grantedNew,
                            directSent,
                            actualArrivals);
                }
                sfu.addSpilloverToBacklog(ac);
            }
            if (forecasts != null) {
                metrics.recordSfuBudget(frameStartUs, preGrantMode, budget, firstGrant, actual);
            }
            if (sfu.totalBacklogPackets() != before + received - forwarded) {
                throw new IllegalStateException("Inconsistent SFU queue balance");
            }
            sfu.refreshDbrLedger();
        }

        long totalGuardBits = (long) activeBurstCount * guardOverheadBits;
        if (occupiedBits != payloadBits + idleBits + totalGuardBits
                || occupiedBits != frameCapacityBits - remainingFreeBits || occupiedBits > frameCapacityBits) {
            throw new IllegalStateException("Inconsistent PON microframe bit budget");
        }
        lastFrameUs = frameStartUs;
        metrics.recordPonFrameBits(frameStartUs, payloadBits, idleBits, totalGuardBits, frameCapacityBits);
        return new FrameOutcome(payloadBits, idleBits, totalGuardBits, clippedBits, spillBits);
    }

    private void lockFrameBwmap(
            long frameStartUs,
            Mfu mfu,
            ArrivalForecast[][] forecasts) {
        int sfus = mfu.sfus.length;
        Arrays.fill(sfuActive, false);
        for (int s = 0; s < sfus; s++) {
            Arrays.fill(newSlots[s], 0);
            Arrays.fill(requestedSlots[s], 0);
        }
        remainingFreeBits = frameCapacityBits;
        activeBurstCount = 0;

        long subIdx = (frameStartUs % config.wifiCycleUs()) / config.ponFrameUs();
        int rotation = Math.floorMod(subIdx + frameStartUs / config.wifiCycleUs(), sfus);

        // 各 AC 的已上报积压在同类预授权之前分配，所有策略使用相同的轮转起点。
        for (AccessCategory ac : AccessCategory.ORDER) {
            int a = ac.ordinal();
            for (int offset = 0; offset < sfus; offset++) {
                int s = (rotation + offset) % sfus;
                int confirmed = mfu.sfus[s].confirmedBacklogPackets(ac);
                oldSlots[s][a] = reservePackets(s, ac, confirmed);
            }
            if (forecasts != null) {
                for (int offset = 0; offset < sfus; offset++) {
                    int s = (rotation + offset) % sfus;
                    ArrivalForecast fc = forecasts[s][a];
                    if (!Double.isFinite(fc.meanPackets()) || fc.meanPackets() < 0
                            || fc.meanPackets() > fc.scheduledPackets()) {
                        throw new IllegalArgumentException("Arrival forecast outside the scheduled packet budget");
                    }
                    int request = preGrantMode.requestPackets(fc.scheduledPackets(), fc.meanPackets());
                    requestedSlots[s][a] = request;
                    newSlots[s][a] = reservePackets(s, ac, request);
                }
            }
        }

        int next = activeBurstCount;
        for (int s = 0; s < sfus; s++) {
            if (!sfuActive[s]) {
                serviceOrder[next++] = s;
            }
        }
    }

    private int reservePackets(int sfuIdx, AccessCategory ac, int packetDemand) {
        if (packetDemand <= 0) {
            return 0;
        }
        int bits = config.packetBits(ac);
        long guardNeeded = sfuActive[sfuIdx] ? 0L : guardOverheadBits;
        if (remainingFreeBits <= guardNeeded) {
            return 0;
        }
        int granted = (int) Math.min(packetDemand, (remainingFreeBits - guardNeeded) / bits);
        if (granted > 0) {
            if (!sfuActive[sfuIdx]) {
                sfuActive[sfuIdx] = true;
                serviceOrder[activeBurstCount++] = sfuIdx;
            }
            remainingFreeBits -= guardNeeded + (long) granted * bits;
        }
        return granted;
    }
}
