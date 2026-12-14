package dru.fttr.shdars.entity;

import java.util.ArrayDeque;

/**
 * 房间关联终端（STA）物理属性与运行时发送缓存与历史译码状态。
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
        private long attempts;
        private long successes;

        public QueueState(Sta sta) {
            this.sta = sta;
        }

        public void enqueue(Packet packet) {
            queue.addLast(new PendingMpdu(packet));
        }

        /** 仅使用已完成的尝试。冷启动沿用计划量。 */
        public double estimatedSuccessRate() {
            return attempts == 0 ? 1.0 : (double) successes / attempts;
        }

        public void recordDecodeOutcome(boolean success) {
            attempts++;
            if (success) successes++;
        }
    }
}
