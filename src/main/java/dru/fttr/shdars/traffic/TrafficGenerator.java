package dru.fttr.shdars.traffic;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;

/**
 * 按 AC 区分的四类合成业务流量发生器：
 * - VO: 5 ms 周期微抖动小包（修复初始负时间戳漏包边界问题）；
 * - VI: 4 ms 准周期微突发 XR/高清视频切片（支持单周期多切片循环与簇内微秒级交错）；
 * - BE: 两态 Markov On-Off 突发交互流；
 * - BK: 稳态泊松大包流。
 */
public final class TrafficGenerator {
    private final StaGenerator[] generators;
    private final int wifiCycleUs;

    public TrafficGenerator(SimulationConfig config, Sta[][] roomStations, long seed) {
        this.wifiCycleUs = config.wifiCycleUs();
        this.generators = new StaGenerator[config.totalStations()];
        for (Sta[] room : roomStations) {
            for (Sta sta : room) {
                generators[sta.id()] = new StaGenerator(
                        sta,
                        CrnStream.stream(seed, CrnStream.DOMAIN_TRAFFIC, sta.id()),
                        config.loadScale(),
                        wifiCycleUs);
            }
        }
    }

    public List<Packet> generateCycle(int cycle) {
        long startUs = (long) cycle * wifiCycleUs;
        long endUs = startUs + wifiCycleUs;
        List<Packet> batch = new ArrayList<>();
        for (StaGenerator gen : generators) {
            gen.emit(startUs, endUs, batch);
        }
        return batch;
    }

    private static final class StaGenerator {
        private final Sta sta;
        private final SplittableRandom random;
        private final double loadScale;
        private final int wifiCycleUs;
        private long nominalUs;
        private long nextVoiceUs;
        private int sequence;
        private boolean burstOn;
        private final ArrayList<Long> scratchArrivals = new ArrayList<>();

        StaGenerator(Sta sta, SplittableRandom random, double loadScale, int wifiCycleUs) {
            this.sta = sta;
            this.random = random;
            this.loadScale = loadScale;
            this.wifiCycleUs = wifiCycleUs;
            this.nominalUs = switch (sta.ac()) {
                case VO -> random.nextInt(5_000);
                case VI -> random.nextInt(4_000);
                default -> 0L;
            };
            // Clamp >= 0 so cycle 0 never silently drops a negative-jitter initial VO packet
            this.nextVoiceUs = Math.max(0L, nominalUs + random.nextInt(-200, 201));
            this.burstOn = random.nextBoolean();
        }

        void emit(long startUs, long endUs, List<Packet> out) {
            // 负载为零表示关闭业务，正负载仅缩放数据流，语音仍按 5 ms 周期发送。
            if (loadScale <= 0.0) {
                return;
            }
            switch (sta.ac()) {
                case VO -> {
                    while (nextVoiceUs < endUs) {
                        if (nextVoiceUs >= startUs) {
                            emitPacket(nextVoiceUs, out);
                        }
                        nominalUs += 5_000L;
                        nextVoiceUs = Math.max(startUs, nominalUs + random.nextInt(-200, 201));
                    }
                }
                case VI -> {
                    while (nominalUs < endUs) {
                        double meanCluster = 4_000.0 * sta.ac().offeredRateMbps * loadScale / sta.ac().bits;
                        int count = samplePoisson(meanCluster);
                        for (int k = 0; k < count; k++) {
                            long pktTime = Math.min(endUs - 1, nominalUs + (long) Math.min(k * 2, 80));
                            emitPacket(pktTime, out);
                        }
                        nominalUs += 4_000L;
                    }
                }
                case BE, BK -> {
                    if (sta.ac() == AccessCategory.BE && random.nextDouble() < 0.20) {
                        burstOn = !burstOn;
                    }
                    double rateMbps = sta.ac() == AccessCategory.BK
                            ? sta.ac().offeredRateMbps
                            : (burstOn ? 2.0 * sta.ac().offeredRateMbps : 0.0);
                    double meanCount = wifiCycleUs * rateMbps * loadScale / sta.ac().bits;
                    int count = samplePoisson(meanCount);
                    if (count <= 0) {
                        return;
                    }
                    scratchArrivals.clear();
                    for (int i = 0; i < count; i++) {
                        scratchArrivals.add(startUs + random.nextInt(wifiCycleUs));
                    }
                    scratchArrivals.sort(Comparator.naturalOrder());
                    for (long t : scratchArrivals) {
                        emitPacket(t, out);
                    }
                }
            }
        }

        private void emitPacket(long generatedUs, List<Packet> out) {
            long packetId = ((long) sta.id() << 32) | Integer.toUnsignedLong(sequence++);
            out.add(new Packet(packetId, sta.id(), sta.sfuId(), sta.ac(), generatedUs));
        }

        private int samplePoisson(double mean) {
            if (mean <= 0.0) {
                return 0;
            }
            int count = 0;
            double sum = -Math.log1p(-random.nextDouble());
            while (sum < mean) {
                count++;
                sum -= Math.log1p(-random.nextDouble());
            }
            return count;
        }
    }
}
