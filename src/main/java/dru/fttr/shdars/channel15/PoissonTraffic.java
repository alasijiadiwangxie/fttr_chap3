package dru.fttr.shdars.channel15;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/** 每个终端独立的泊松过程。周期内条件到达时刻均匀分布，所有方案共享同一批初始包。 */
final class PoissonTraffic {
    static final int[] MBPS = {10, 40, 40, 30};
    private final SimulationConfig config;
    private final SplittableRandom[] rng;
    private final int[] seq;
    private final double[] stop = new double[4];
    private int[] times = new int[24];
    private final ArrayList<Packet> batch = new ArrayList<>(160);

    PoissonTraffic(SimulationConfig config, int seed) {
        this.config = config;
        rng = new SplittableRandom[config.totalStations()];
        seq = new int[rng.length];
        Arrays.setAll(rng, i -> CrnStream.stream(seed, CrnStream.DOMAIN_TRAFFIC, i));
        for (AccessCategory ac : AccessCategory.ORDER) {
            int a = ac.ordinal();
            double lambda = (double) MBPS[a] * config.wifiCycleUs() / config.packetBits(ac);
            stop[a] = Math.exp(-lambda);
        }
    }

    static Sta[][] rooms(SimulationConfig config) {
        Sta[][] rooms = new Sta[config.sfuCount()][config.stasPerSfu()];
        for (int s = 0; s < rooms.length; s++) {
            for (int i = 0; i < rooms[s].length; i++) {
                rooms[s][i] = new Sta(s * rooms[s].length + i, i, s, AccessCategory.ORDER[i % 4],
                        Double.NaN, Double.NaN, false);
            }
        }
        return rooms;
    }

    List<Packet> arrive(long startUs) {
        batch.clear();
        for (int id = 0; id < rng.length; id++) {
            int a = id % 4;
            SplittableRandom r = rng[id];
            int count = 0;
            for (double x = r.nextDouble(); x > stop[a]; x *= r.nextDouble()) count++;
            if (count > times.length) times = new int[count];
            for (int n = 0; n < count; n++) times[n] = r.nextInt(config.wifiCycleUs());
            Arrays.sort(times, 0, count);
            AccessCategory ac = AccessCategory.ORDER[a];
            for (int n = 0; n < count; n++) {
                long key = ((long) id << 32) | Integer.toUnsignedLong(seq[id]++);
                batch.add(new Packet(key, id, id / config.stasPerSfu(), ac, startUs + times[n], config.packetBits(ac)));
            }
        }
        return batch;
    }
}
