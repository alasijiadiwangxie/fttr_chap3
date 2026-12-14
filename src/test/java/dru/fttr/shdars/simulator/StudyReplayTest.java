package dru.fttr.shdars.simulator;

import dru.fttr.shdars.config.ConfigLoader;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;

import java.util.List;
import java.util.Map;
import java.util.Properties;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;
import static dru.fttr.shdars.config.SchemePolicy.*;

public final class StudyReplayTest {
    private StudyReplayTest() {}

    public static void runAll() {
        var base = SimulationConfig.defaults().withHorizon(120, 20).withTopology(2,8,.5);
        verifyDesign(base);
        for (var rule : List.of(SimulationConfig.McsRule.TARGET_PER, SimulationConfig.McsRule.FIXED_8)) {
            var cfg = base.withMcsRule(rule).withInterference(.2, 6);
            var run = FttrUplinkSimulator.runSeed(cfg, 37, STUDY);
            var sh = metrics(run, SH_DARS);
            var raw = metrics(run, SH_DARS_RAW);
            sameRadio(sh, raw);
            check(sh.get("requested_bits") <= sh.get("scheduled_bits"), "bounded demand");
            near(raw.get("scheduled_bits"), raw.get("requested_bits"), 0, "raw request");
            check(sh.get("requested_bits") < raw.get("requested_bits"), "corrected grant exercised");
            check(sh.equals(metrics(FttrUplinkSimulator.runSeed(cfg,37,List.of(SH_DARS)), SH_DARS)),
                    "removing baselines preserves the exact SH-DARS trace");
            var slow = metrics(FttrUplinkSimulator.runSeed(cfg.withPonAndLoad(.2,cfg.loadScale()),
                    37,List.of(SH_DARS)), SH_DARS);
            sameRadio(sh, slow);
            near(sh.get("pon_budget_mismatch"), slow.get("pon_budget_mismatch"), 0, "capacity is not forecast error");
            check(slow.get("pon_clip_spill_ratio") > sh.get("pon_clip_spill_ratio"), "capacity pressure");
            check(metrics(run,DARS).get("hybrid_share") == 0 && metrics(run,RRU_AWARE).get("hybrid_share") == 0,
                    "no RD or DR in pure strategies");

            Properties p = new Properties();
            p.setProperty("phy.subblockCount", "1");
            var one = FttrUplinkSimulator.runSeed(cfg.withOverrides(p).withFixedInterference(1,8),37,STUDY);
            check(metrics(one, SH_DARS).equals(metrics(one,DARS)), "one block makes SH-DARS identical to DARS");

            var flat = FttrUplinkSimulator.runSeed(cfg.withInterference(0,0), 37, STUDY);
            check(metrics(flat, RRU_AWARE).equals(metrics(flat, SH_DARS)), "flat, no extra gain from mapping");
            var stable = FttrUplinkSimulator.runSeed(cfg.withFixedInterference(0, 0).withSigmaFsDb(4), 37, STUDY);
            sameRadio(metrics(stable,SH_DARS),metrics(stable,SH_DARS_RAW));
        }
    }

    private static void verifyDesign(SimulationConfig base) {
        var points = ConfigLoader.buildSuite("study", base);
        check(points.size() == 44, "two rate policies, 22 scenarios each");
        for (int i = 0; i < 22; i++) {
            var p = points.get(i);
            var fixed = points.get(i+22);
            check(p.config().mcsRule() == SimulationConfig.McsRule.TARGET_PER
                    && fixed.suite().equals(p.suite() + "_fixed8")
                    && fixed.config().toJsonObject().equals(p.config()
                        .withMcsRule(SimulationConfig.McsRule.FIXED_8).toJsonObject()), "paired MCS controls");
            int k = (int)p.sweepValue();
            var cfg = p.config();
            switch (p.suite()) {
                case "fading" -> check(cfg.obssInterferenceProb() == 0 && cfg.sigmaFsDb() == k, "only fading");
                case "strength" -> check(cfg.sigmaFsDb() == 0 && cfg.obssDropDb() == k, "only OBSS loss");
                case "capacity" -> check(cfg.ponUpstreamGbps() == p.sweepValue(), "PON line rate");
                case "blocks" -> check((cfg.obssMask() & 15) == 1
                        && Integer.bitCount(cfg.obssMask() >>> 4) == k, "fixed lower block");
                case "single" -> check(cfg.subblockCount() == 1, "80 MHz");
                default -> throw new AssertionError("unknown study group");
            }
        }
    }

    private static void sameRadio(Map<String,Double> a, Map<String,Double> b) {
        for (String key : a.keySet()) {
            if (key.startsWith("wireless_") || key.startsWith("layout_") || key.endsWith("_generated")
                    || key.endsWith("_retry_dropped") || key.endsWith("_decode_failure_ratio")
                    || List.of("actual_arrival_bits","scheduled_bits","sta_tx_energy_mj","hit_fraction_mean").contains(key))
                check(a.get(key).equals(b.get(key)), "same wireless outcome: " + key);
        }
    }

    private static Map<String,Double> metrics(FttrUplinkSimulator.SeedRun run, SchemePolicy policy) {
        return run.schemeResults().stream().filter(s -> s.policy() == policy).findFirst().orElseThrow().metrics();
    }
}
