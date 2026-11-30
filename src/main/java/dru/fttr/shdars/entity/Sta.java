package dru.fttr.shdars.entity;

import java.util.ArrayDeque;

/**
 * 房间关联终端（STA）物理属性与运行时发送缓存/BSR 上报状态。
 */
public record Sta(
        int id,
        int localIndex,
        int sfuId,
        AccessCategory ac,
        double distanceMeters,
        double pathLossDb,
        boolean edgeLimited) {

    public static final class PendingMpdu {
        public final Packet packet;
        public int attempts;

        public PendingMpdu(Packet packet) {
            this.packet = packet;
        }
    }

    public static final class QueueState {
        public final Sta sta;
        public final ArrayDeque<PendingMpdu> queue = new ArrayDeque<>();
        private int bsrReportedPackets;
        private long bsrHeadGeneratedUs;
        private double perEwma;

        public QueueState(Sta sta) {
            this.sta = sta;
        }

        public void enqueue(Packet packet) {
            queue.addLast(new PendingMpdu(packet));
        }

        public void updateBsrSnapshot(long cycleEndUs) {
            if (queue.isEmpty()) {
                bsrReportedPackets = 0;
                bsrHeadGeneratedUs = cycleEndUs;
            } else {
                // IEEE 802.11 BSR buffer status report snapshot at cycle end
                bsrReportedPackets = queue.size();
                bsrHeadGeneratedUs = queue.peekFirst().packet.generatedUs();
            }
        }

        public int schedulablePackets(boolean idealBsr) {
            return idealBsr ? queue.size() : Math.min(queue.size(), bsrReportedPackets);
        }

        public long reportedHeadUs(long nowUs, boolean idealBsr) {
            if (idealBsr) {
                PendingMpdu head = queue.peekFirst();
                return head == null ? nowUs : head.packet.generatedUs();
            }
            return bsrReportedPackets > 0 ? bsrHeadGeneratedUs : nowUs;
        }

        public void recordDecodeOutcome(boolean success) {
            perEwma = 0.85 * perEwma + 0.15 * (success ? 0.0 : 1.0);
        }

        public double perEwma() {
            return perEwma;
        }
    }
}
