package dru.fttr.sim;

import java.util.Random;

public final class TrafficGenerator {
    private TrafficGenerator() {
    }

    public static void generateForCycle(SimulationState state, SimConfig config, Random random, int cycle) {
        for (Sta sta : state.allStas()) {
            double lambda = sta.priority.offeredRateBps * config.trafficLoadScale
                    * config.wifiCycleSeconds / sta.priority.packetBits();
            int packets = poisson(lambda, random);
            for (int i = 0; i < packets; i++) {
                sta.enqueue(new Packet(sta.priority, cycle, sta.priority.packetBits()));
            }
        }
    }

    static int poisson(double lambda, Random random) {
        double limit = Math.exp(-lambda);
        int k = 0;
        double product = 1.0;
        do {
            k++;
            product *= random.nextDouble();
        } while (product > limit);
        return k - 1;
    }
}
