package dru.fttr.shdars.entity;

/**
 * 主光网络单元（MFU = OLT + 集中式光无线联合控制器）运行状态视图。
 */
public final class Mfu {
    public final Sfu[] sfus;
    private final Sta.QueueState[] flatStaIndex;

    public Mfu(Sta[][] roomStations) {
        this.sfus = new Sfu[roomStations.length];
        int totalStas = 0;
        for (Sta[] room : roomStations) {
            totalStas += room.length;
        }
        this.flatStaIndex = new Sta.QueueState[totalStas];
        for (int s = 0; s < roomStations.length; s++) {
            sfus[s] = new Sfu(s, roomStations[s]);
            for (Sta.QueueState qs : sfus[s].staQueues) {
                flatStaIndex[qs.sta.id()] = qs;
            }
        }
    }

    public void enqueueGeneratedPackets(Iterable<Packet> packets) {
        for (Packet packet : packets) {
            flatStaIndex[packet.staId()].enqueue(packet);
        }
    }

    public void updateAllBsrSnapshots(long cycleEndUs) {
        for (Sta.QueueState qs : flatStaIndex) {
            qs.updateBsrSnapshot(cycleEndUs);
        }
    }

    public int totalOpticalBacklogPackets() {
        int sum = 0;
        for (Sfu sfu : sfus) {
            sum += sfu.totalBacklogPackets();
        }
        return sum;
    }
}
