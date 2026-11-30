package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.traffic.CrnStream;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * 室内多房间 6 GHz 终端空间分布与路径损耗生成器。
 */
public final class IndoorTopology {
    private static final double CENTER_FREQ_GHZ = 6.175;

    private IndoorTopology() {}

    public static Sta[][] createRooms(SimulationConfig config, long seed) {
        Sta[][] rooms = new Sta[config.sfuCount()][config.stasPerSfu()];
        int stasPerRoom = config.stasPerSfu();
        for (int sfu = 0; sfu < config.sfuCount(); sfu++) {
            Integer[] shuffled = new Integer[stasPerRoom];
            Arrays.setAll(shuffled, i -> i);
            SplittableRandom placementRng = CrnStream.stream(seed, CrnStream.DOMAIN_TOPOLOGY, sfu);
            for (int i = stasPerRoom - 1; i > 0; i--) {
                int j = placementRng.nextInt(i + 1);
                Integer tmp = shuffled[i];
                shuffled[i] = shuffled[j];
                shuffled[j] = tmp;
            }
            int edgeCount = (int) Math.round(config.edgeStaRatio() * stasPerRoom);
            for (int rank = 0; rank < stasPerRoom; rank++) {
                int local = shuffled[rank];
                int globalId = sfu * stasPerRoom + local;
                boolean edge = rank < edgeCount;
                SplittableRandom staRng = CrnStream.stream(seed, CrnStream.DOMAIN_TOPOLOGY, config.sfuCount() + globalId);
                double distance = edge ? staRng.nextDouble(6.5, 12.0) : staRng.nextDouble(1.5, 5.0);
                double wallLoss = edge ? staRng.nextDouble(6.0, 11.0) : 0.0;
                double shadowing = 2.0 * staRng.nextGaussian();
                double pathLossDb = 40.05
                        + 20.0 * Math.log10(CENTER_FREQ_GHZ)
                        + 20.0 * Math.log10(Math.min(distance, 5.0))
                        + (distance > 5.0 ? 35.0 * Math.log10(distance / 5.0) : 0.0)
                        + wallLoss
                        + shadowing;
                AccessCategory ac = AccessCategory.ORDER[local % AccessCategory.ORDER.length];
                rooms[sfu][local] = new Sta(globalId, local, sfu, ac, distance, pathLossDb, edge);
            }
        }
        return rooms;
    }
}
