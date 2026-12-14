package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.phy.Ru242TonePlan;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class InterferenceMaskTest {
    private InterferenceMaskTest() {}

    public static void runAll() {
        var base = SimulationConfig.defaults().withTopology(2, 2, 0);
        for (int mask = 0; mask < 256; mask++) {
            var cfg = base.withFixedInterference(mask, 10);
            var obss = new ObssInterference(cfg, 23);
            obss.advanceToCycle(100);
            for (int g = 0; g < 288; g++) {
                near((mask & (1 << (g / 36))) == 0 ? 1 : 0.1, obss.attenuationAt(1, g), 1e-14,
                        "only configured 20 MHz bands attenuate");
            }
            for (var mode : RuMode.values()) for (int b = 0; b < 2; b++) for (int slot = 0; slot < 4; slot++) {
                var plan = Ru242TonePlan.of(mode, slot);
                int seen = 0, expected = 0;
                for (int k = 0; k < plan.groupCount(); k++) {
                    if (obss.attenuationAt(0, b * 144 + plan.group(k)) < 1) seen += plan.weight(k);
                }
                for (int k = 0; k < 234; k++) {
                    int seg = 4 * b + (plan.dataTone(k) + 512) / 256;
                    if ((mask & (1 << seg)) != 0) expected++;
                }
                check(seen == expected, "weighted frequency bins reproduce the per-tone interference mask");
            }
        }
        boolean rejected = false;
        try {
            base.withFixedInterference(256, 3);
        } catch (IllegalArgumentException ex) {
            rejected = true;
        }
        check(rejected, "reject masks outside 160 MHz");
        var cfg = base.withFixedInterference(1, 10).withSigmaFsDb(4);
        var truth = new ChannelTruth(cfg, 27);
        var obss = new ObssInterference(cfg, 27);
        var report = new ChannelReport(cfg, 27);
        report.observePrevious(0, truth, obss);
        near(1, report.reportedLinearGain()[0][0], 0, "no initial information");
        truth.advanceToCycle(0);
        double previous = truth.actualLinearGain()[0][0];
        report.observePrevious(1, truth, obss);
        truth.advanceToCycle(1);
        near(0.1 * Math.pow(previous, truth.alphaTime()), report.reportedLinearGain()[0][0], 1e-12,
                "CSI excludes current innovation");
        near(16 * (1 - truth.alphaTime() * truth.alphaTime()), report.conditionalVarianceDb2(), 1e-12,
                "one step residual variance");
    }
}
