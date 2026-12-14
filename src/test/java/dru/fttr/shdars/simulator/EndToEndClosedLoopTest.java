package dru.fttr.shdars.simulator;

import dru.fttr.shdars.config.ConfigLoader;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;

import java.util.List;
import java.util.Map;
import java.util.Properties;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class EndToEndClosedLoopTest {
    private EndToEndClosedLoopTest() {}

    public static void runAll() {
        SimulationConfig base = SimulationConfig.defaults().withHorizon(160, 40);
        verifyControls(base);
        verifyPairedRuns(base);
        verifyUniformEndpoints(base);
        verifyRetryAndWindowAccounting(base);
    }

    private static void verifyControls(SimulationConfig base) {
        for (var pt : ConfigLoader.buildSuite("all", base)) {
            Properties one = new Properties();
            one.setProperty(pt.sweepParam(), Double.toString(pt.sweepValue()));
            var ref = pt.suite().equals("cesm") ? base.withMapping(SimulationConfig.SinrMapping.CESM) : base;
            check(pt.config().toJsonObject().equals(ref.withOverrides(one).toJsonObject()),
                    "a sweep must change only its stated parameter");
        }
        for (String[] pair : new String[][]{{"channel.obssInterferenceProb", "NaN"},
                {"channel.obssDropDb", "-1"}, {"sim.ponGuardUs", "125"}, {"mac.maxRetries", "-2"},
                {"pon.upstreamGbps", "0.02"}, {"channel.freqCorrelation", "1.01"}, {"phy.spatialStreams", "3"},
                {"pon.kappaScale", "1"}}) {
            Properties invalid = new Properties();
            invalid.setProperty(pair[0], pair[1]);
            boolean rejected = false;
            try {
                base.withOverrides(invalid);
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            check(rejected, "reject invalid or obsolete key " + pair[0]);
        }
    }

    private static void verifyPairedRuns(SimulationConfig base) {
        var cfg = base.withPonAndLoad(2.5, base.loadScale()).withSigmaFsDb(2);
        var run = FttrUplinkSimulator.runSeed(cfg, 101L);
        check(run.schemeResults().size() == 6, "full two by three design");
        check(run.schemeResults().equals(FttrUplinkSimulator.runSeed(cfg, 101L).schemeResults()),
                "same seed reproduces every metric");
        for (var result : run.schemeResults()) {
            var policy = result.policy();
            var m = result.metrics();
            var radio = metrics(run, policy.radio == SchemePolicy.Radio.DRU ? SchemePolicy.DRU_REPORT : SchemePolicy.RRU_REPORT);
            for (String name : List.of("wireless_attempts", "scheduled_bits", "actual_arrival_bits",
                    "wireless_failure_ratio", "wireless_retrans_ratio", "sta_tx_energy_mj")) {
                near(radio.get(name), m.get(name), 0, "same radio trace: " + name);
            }
            near(metrics(run, SchemePolicy.RRU_PLAN).get("offered_mbps"), m.get("offered_mbps"), 0, "common traffic");
            near(m.get("pon_undergrant_spill_ratio"), m.get("pon_clip_spill_ratio") + m.get("pon_underrequest_ratio"),
                    1e-12, "each delayed bit has one cause");
            check(m.get("direct_bits") <= m.get("granted_bits") && m.get("granted_bits") <= m.get("requested_bits"),
                    "grant bounds");
            near(1 - m.get("direct_bits") / m.get("actual_arrival_bits"),
                    m.get("pon_undergrant_spill_ratio"), 1e-12, "arrival conservation");
            switch (policy.preGrantMode) {
                case REPORT -> {
                    near(0, m.get("requested_bits"), 0, "no pre-grant");
                    check(m.get("forecast_rmse_packets").isNaN() && m.get("pon_overgrant_waste_ratio").isNaN(),
                            "no forecast or reservation is not a zero-error forecast");
                }
                case PLAN -> near(m.get("scheduled_bits"), m.get("requested_bits"), 0, "plan requests all");
                case PREDICT -> check(m.get("requested_bits") <= m.get("scheduled_bits"), "bounded prediction");
            }
        }
        var only = FttrUplinkSimulator.runSeed(cfg, 101L, List.of(SchemePolicy.DRU_PREDICT));
        check(only.schemeResults().get(0).metrics().equals(metrics(run, SchemePolicy.DRU_PREDICT)),
                "adding optical baselines does not change the result");
    }

    private static void verifyUniformEndpoints(SimulationConfig base) {
        for (var mapping : SimulationConfig.SinrMapping.values()) {
            for (double p : new double[]{0, 1}) {
                var cfg = base.withMapping(mapping).withInterference(p, 6);
                var run = FttrUplinkSimulator.runSeed(cfg, 7);
                check(metrics(run, SchemePolicy.RRU_PREDICT).equals(metrics(run, SchemePolicy.DRU_PREDICT)),
                        "flat channel with uniform interference must be identical for both RU modes");
            }
        }
    }

    private static void verifyRetryAndWindowAccounting(SimulationConfig base) {
        Properties changes = new Properties();
        changes.setProperty("mac.maxRetries", "0");
        changes.setProperty("sim.ponFrameUs", "50");
        var cfg = base.withOverrides(changes).withInterference(1, 10);
        var m = metrics(FttrUplinkSimulator.runSeed(cfg, 19), SchemePolicy.RRU_PLAN);
        check(m.get("wireless_failure_ratio") > 0 && m.get("retry_drop_ratio") > 0, "failed attempts are counted");
        near(0, m.get("wireless_retrans_ratio"), 0, "zero retries regardless of failures");
        var empty = metrics(FttrUplinkSimulator.runSeed(base.withPonAndLoad(10, 0), 1), SchemePolicy.DRU_PREDICT);
        near(0, empty.get("total_goodput_mbps"), 0, "zero load");
        check(empty.get("optical_avg_us").isNaN(), "empty delay denominator");
        var ci = ExperimentExporter.computeCi95(new double[]{1, Double.NaN, 3});
        near(2, ci.mean(), 0, "finite paired samples only");
        near(14.7062, ci.high(), 1e-6, "two samples use Student t");
    }

    private static Map<String, Double> metrics(FttrUplinkSimulator.SeedRun run, SchemePolicy policy) {
        return run.schemeResults().stream().filter(r -> r.policy() == policy).findFirst().orElseThrow().metrics();
    }
}
