package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.traffic.CrnStream;
import dru.fttr.shdars.traffic.TrafficGenerator;

import java.util.List;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class ChannelAndTrafficTest {
    private ChannelAndTrafficTest() {}

    public static void runAll() {
        verifyCrnIsolationAndDeterminism();
        verifyVoiceZeroCycleNoDroppedNegativeTimestamps();
        verifyUnbiasedChannelPosteriorAndObss();
    }

    private static void verifyCrnIsolationAndDeterminism() {
        check(CrnStream.stream(7, CrnStream.DOMAIN_TOPOLOGY, 2).nextLong()
                != CrnStream.stream(7, CrnStream.DOMAIN_TRAFFIC, 1).nextLong(),
                "distinct domain/entity coordinates must produce distinct RNG streams");
        check(CrnStream.decodeUniform(42, 1001L, 1) == CrnStream.decodeUniform(42, 1001L, 1),
                "stateless decode draw must be deterministic");
        check(CrnStream.decodeUniform(42, 1001L, 1) != CrnStream.decodeUniform(42, 1001L, 2),
                "retry attempts must draw independent uniforms");
    }

    private static void verifyVoiceZeroCycleNoDroppedNegativeTimestamps() {
        SimulationConfig cfg = SimulationConfig.defaults().withHorizon(50, 0).withTopology(4, 16, 0.5);
        int totalVoPackets = 0;
        for (int seed = 1; seed <= 20; seed++) {
            Sta[][] rooms = IndoorTopology.createRooms(cfg, seed);
            TrafficGenerator gen = new TrafficGenerator(cfg, rooms, seed);
            for (int c = 0; c < 50; c++) {
                long start = c * 1000L;
                long end = start + 1000L;
                List<Packet> pkts = gen.generateCycle(c);
                for (Packet p : pkts) {
                    check(p.generatedUs() >= start && p.generatedUs() < end,
                            "every generated packet timestamp must fall inside [start, end)");
                    if (p.ac() == AccessCategory.VO) {
                        totalVoPackets++;
                    }
                }
            }
        }
        // 16 VO STAs per seed * 20 seeds * (50 ms / 5 ms = 10 packets) = 3200 expected packets
        near(3200.0, totalVoPackets, 40.0, "VO periodic generator must emit ~10 packets per 50 ms without losing t=0 packets");
    }

    private static void verifyUnbiasedChannelPosteriorAndObss() {
        SimulationConfig cfg = SimulationConfig.defaults()
                .withTopology(2, 4, 0.5)
                .withSigmaFsDb(6.0)
                .withChannelDynamics(2, 8.0, 0.25);
        ChannelTruth truth = new ChannelTruth(cfg, 99);
        ChannelReport report = new ChannelReport(cfg, 99);
        ObssInterference obss = new ObssInterference(cfg, 99);

        double sumTrueDb = 0.0;
        double sumRepDb = 0.0;
        long samples = 0;
        int attenuatedSegments = 0;

        for (int c = 0; c < 200; c++) {
            truth.advanceToCycle(c);
            report.observeCycle(c, truth);
            obss.advanceToCycle(c);
            if (c >= 10) {
                for (int s = 0; s < cfg.totalStations(); s++) {
                    for (int g = 0; g < cfg.totalToneGroups(); g++) {
                        sumTrueDb += 10.0 * Math.log10(truth.actualLinearGain()[s][g]);
                        sumRepDb += 10.0 * Math.log10(report.reportedLinearGain()[s][g]);
                        samples++;
                    }
                }
                for (int sfu = 0; sfu < cfg.sfuCount(); sfu++) {
                    for (int seg = 0; seg < 8; seg++) {
                        if (obss.attenuationAt(sfu, seg * 36) < 0.999) {
                            attenuatedSegments++;
                        }
                    }
                }
            }
        }
        near(0.0, sumTrueDb / samples, 0.35, "true fading dB mean is centered at 0 dB");
        near(0.0, sumRepDb / samples, 0.25, "MMSE reported dB mean has zero systematic shrinkage bias");
        // 190 cycles * 2 SFUs * 8 segments = 3040 trials; at p=0.25 expected hits = 760
        near(760.0, attenuatedSegments, 120.0,
                "OBSS 20MHz burst interference triggers around configured p=0.25");
    }
}
