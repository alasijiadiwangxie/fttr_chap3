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
        verifyFlatChannel();
        verifyChannelReport();
        verifyPairedInterference();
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

    private static void verifyFlatChannel() {
        SimulationConfig cfg = SimulationConfig.defaults().withSigmaFsDb(0.0);
        ChannelTruth truth = new ChannelTruth(cfg, 99);
        ChannelReport report = new ChannelReport(cfg, 99);
        for (int cycle = 0; cycle < 3; cycle++) {
            truth.advanceToCycle(cycle);
            report.observeCycle(cycle, truth);
            for (int s = 0; s < cfg.totalStations(); s++) {
                for (int g = 0; g < cfg.totalToneGroups(); g++) {
                    near(1.0, truth.actualLinearGain()[s][g], 0.0, "flat channel gain");
                    near(1.0, report.reportedLinearGain()[s][g], 0.0, "flat channel report");
                }
            }
        }
    }

    private static void verifyChannelReport() {
        SimulationConfig cfg = SimulationConfig.defaults()
                .withTopology(2, 4, 0.5)
                .withSigmaFsDb(6.0);
        ChannelTruth truth = new ChannelTruth(cfg, 99, 2);
        ChannelTruth live = new ChannelTruth(cfg, 99);
        ChannelReport report = new ChannelReport(cfg, 99, 1.5);

        double sumTrueDb = 0.0;
        double sumRepDb = 0.0;
        long samples = 0;

        for (int c = 0; c < 200; c++) {
            truth.advanceToCycle(c);
            live.advanceToCycle(c);
            report.observeCycle(c, truth);
            near(truth.actualLinearGain()[0][0], live.actualLinearGain()[0][0], 0.0,
                    "retaining CSI history must not change channel evolution");
            double corr = Math.pow(truth.alphaTime(), Math.min(c, 2));
            near(36.0 * (1.0 - corr * corr * 36.0 / (36.0 + 2.25)),
                    report.conditionalVarianceDb2(), 1e-12, "variance follows actual age at startup");
            if (c >= 10) {
                for (int s = 0; s < cfg.totalStations(); s++) {
                    for (int g = 0; g < cfg.totalToneGroups(); g++) {
                        sumTrueDb += 10.0 * Math.log10(truth.actualLinearGain()[s][g]);
                        sumRepDb += 10.0 * Math.log10(report.reportedLinearGain()[s][g]);
                        samples++;
                    }
                }
            }
        }
        near(0.0, sumTrueDb / samples, 0.35, "true fading dB mean is centered at 0 dB");
        near(0.0, sumRepDb / samples, 0.25, "reported fading is centered in dB");
    }

    private static void verifyPairedInterference() {
        SimulationConfig cfg = SimulationConfig.defaults().withTopology(2, 4, 0.5);
        ObssInterference none = new ObssInterference(cfg.withInterference(0.0, 10.0), 99);
        ObssInterference low = new ObssInterference(cfg.withInterference(0.25, 10.0), 99);
        ObssInterference high = new ObssInterference(cfg.withInterference(0.75, 10.0), 99);
        ObssInterference all = new ObssInterference(cfg.withInterference(1.0, 10.0), 99);
        int hits = 0;
        int trials = 0;
        double blockDeviationSum = 0.0;
        for (int cycle = 0; cycle < 1000; cycle++) {
            none.advanceToCycle(cycle);
            low.advanceToCycle(cycle);
            high.advanceToCycle(cycle);
            all.advanceToCycle(cycle);
            for (int sfu = 0; sfu < cfg.sfuCount(); sfu++) {
                int blockHits = 0;
                for (int g = 0; g < cfg.totalToneGroups(); g += 36) {
                    near(1.0, none.attenuationAt(sfu, g), 0.0, "p=0 leaves every segment clear");
                    near(0.1, all.attenuationAt(sfu, g), 1e-14, "p=1 applies 10 dB to every segment");
                    double attenuation = low.attenuationAt(sfu, g);
                    near(attenuation, low.attenuationAt(sfu, g + 35), 0.0, "same 20 MHz segment");
                    check(attenuation >= high.attenuationAt(sfu, g), "larger p retains every earlier hit");
                    if (attenuation < 1.0) {
                        near(0.1, attenuation, 1e-14, "fixed attenuation on hit");
                        hits++;
                        blockHits++;
                    }
                    trials++;
                    if ((g + 36) % cfg.toneGroupsPerSubblock() == 0) {
                        double deviation = blockHits / 4.0 - 0.25;
                        blockDeviationSum += deviation * deviation;
                        blockHits = 0;
                    }
                }
            }
        }
        near(0.25, (double) hits / trials, 0.02, "20 MHz hit frequency tracks p");
        near(0.25 * 0.75 / 4, blockDeviationSum / (trials / 4), 0.005,
                "the hit fraction across four independent 20 MHz segments has variance p(1-p)/4");
    }
}
