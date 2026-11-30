package dru.fttr.shdars.simulator;

import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;

import java.util.Locale;
import java.util.Map;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class EndToEndClosedLoopTest {
    private EndToEndClosedLoopTest() {}

    public static void runAll() {
        verifyCrnDeterminismAndAllFiveSchemes();
        verifyFlatConvergenceAndHarshChannelAdvantage();
    }

    private static void verifyCrnDeterminismAndAllFiveSchemes() {
        SimulationConfig cfg = SimulationConfig.defaults()
                .withHorizon(120, 20)
                .withTopology(4, 8, 0.5);
        FttrUplinkSimulator.SeedRun run1 = FttrUplinkSimulator.runSeed(cfg, 101L);
        FttrUplinkSimulator.SeedRun run2 = FttrUplinkSimulator.runSeed(cfg, 101L);
        check(run1.schemeResults().equals(run2.schemeResults()), "closed-loop simulation must be 100% deterministic");
        check(run1.schemeResults().size() == SchemePolicy.ALL.length, "all 5 schemes B1..SH_DARS must be evaluated");

        Map<String, Double> b1 = run1.schemeResults().get(SchemePolicy.B1_BLIND_RRU_RAW.ordinal()).metrics();
        Map<String, Double> b2 = run1.schemeResults().get(SchemePolicy.B2_LINK_AWARE_RRU_MEAN.ordinal()).metrics();
        Map<String, Double> b3 = run1.schemeResults().get(SchemePolicy.B3_FULL_MODE_DARS.ordinal()).metrics();
        Map<String, Double> sh = run1.schemeResults().get(SchemePolicy.SH_DARS.ordinal()).metrics();

        for (AccessCategory ac : AccessCategory.ORDER) {
            String key = ac.name().toLowerCase(Locale.ROOT) + "_generated";
            check(b1.get(key).equals(sh.get(key)) && b2.get(key).equals(sh.get(key)),
                    "CRN must generate identical packet counts across all 5 closed-loop schemes");
        }
        near(0.0, b1.get("dru_allocation_ratio"), 1e-12, "B1 never allocates DRU");
        near(0.0, b2.get("dru_allocation_ratio"), 1e-12, "B2 never allocates DRU");
        near(0.0, b3.get("mode_hybrid_ratio"), 1e-12, "B3 never selects hybrid mode");
    }

    private static void verifyFlatConvergenceAndHarshChannelAdvantage() {
        // 1. Flat near-field channel: SH_DARS must stay at 100% pure RRU
        SimulationConfig flatCfg = SimulationConfig.defaults()
                .withHorizon(100, 20)
                .withTopology(4, 8, 0.0)
                .withSigmaFsDb(0.0)
                .withChannelDynamics(0, 100.0, 0.0)
                .withPonAndLoad(10.0, 0.6);
        FttrUplinkSimulator.SeedRun flatRun = FttrUplinkSimulator.runSeed(flatCfg, 7L);
        Map<String, Double> flatSh = flatRun.schemeResults().get(SchemePolicy.SH_DARS.ordinal()).metrics();
        near(1.0, flatSh.get("mode_rru_only_ratio"), 1e-12, "SH-DARS stays 100% RRU on flat near-field channel");

        // 2. Harsh fading + edge PSD limit + OBSS + 2.5G PON contention: SH_DARS beats B1 significantly
        SimulationConfig harshCfg = SimulationConfig.defaults()
                .withHorizon(250, 50)
                .withTopology(6, 12, 0.5)
                .withSigmaFsDb(8.0)
                .withChannelDynamics(2, 6.0, 0.20)
                .withPonAndLoad(2.5, 0.85);
        FttrUplinkSimulator.SeedRun harshRun = FttrUplinkSimulator.runSeed(harshCfg, 19L);
        Map<String, Double> b1 = harshRun.schemeResults().get(SchemePolicy.B1_BLIND_RRU_RAW.ordinal()).metrics();
        Map<String, Double> b4 = harshRun.schemeResults().get(SchemePolicy.B4_HYBRID_MEAN.ordinal()).metrics();
        Map<String, Double> sh = harshRun.schemeResults().get(SchemePolicy.SH_DARS.ordinal()).metrics();

        check(sh.get("wireless_retrans_ratio") < b1.get("wireless_retrans_ratio"),
                "SH-DARS reduces wireless retransmission ratio vs Blind-RRU B1");
        check(sh.get("pon_overgrant_waste_ratio") < b1.get("pon_overgrant_waste_ratio"),
                "SH-DARS reduces PON over-grant idle waste vs Raw-PreGrant B1");
        check(sh.get("vi_spill_ratio") <= b4.get("vi_spill_ratio") + 1e-9,
                "Risk-aware pre-grant reduces VI under-grant spillover vs Mean-PreGrant B4");
    }
}
