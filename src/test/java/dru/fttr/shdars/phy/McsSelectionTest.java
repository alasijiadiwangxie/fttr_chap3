package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.config.SimulationConfig.McsRule;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Sta;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;
import static dru.fttr.shdars.phy.LinkPerformance.*;

/** 选档只依赖长期预算。导出的是拓扑初始化时的静态数据，不重复计算各调度方案。 */
public final class McsSelectionTest {
    private McsSelectionTest() {}

    public static void runAll() {
        var base = SimulationConfig.defaults();
        check(base.mcsRule() == McsRule.TARGET_PER && base.sinrMapping() == SimulationConfig.SinrMapping.RBIR,
                "primary study uses RBIR");
        check(REFERENCE_BITS == 11664 && TARGET_PER == .1, "frozen reference policy");
        double[] crossings = {-1.3871,1.6324,4.5326,6.9607,10.6798,14.4375,
                15.9766,17.6432,21.0833,23.0113,26.1722,28.3260};
        for (int m = 0; m < crossings.length; m++) {
            double below = -10, at = 40;
            while (Math.nextUp(below) < at) {
                double mid = (at + below) / 2;
                if (success(m, mid, 11664) >= .90) at = mid;
                else below = mid;
            }
            near(crossings[m], at, .00006, "inverted 90% success for MCS " + m);
            check(selectMcs(at) == m && selectMcs(at + .001) == m, "inclusive threshold");
            check(selectMcs(below) == Math.max(0, m-1), "last representable value below threshold");
        }
        check(selectMcs(50) == 11 && selectMcs(-20) == 0 && success(0, -20, 11664) < .9, "endpoints");
        Properties changes = new Properties();
        changes.setProperty("phy.mcsMarginDb", "40");
        for (McsRule rule : List.of(McsRule.TARGET_PER, McsRule.FIXED_8)) {
            var cfg = base.withMcsRule(rule);
            for (int seed = 1; seed <= 30; seed++) {
                var rooms = IndoorTopology.createRooms(cfg, seed);
                var model = new EesmSinrModel(cfg, rooms);
                var altered = new EesmSinrModel(cfg.withOverrides(changes).withSigmaFsDb(8)
                        .withFixedInterference(255, 12), rooms);
                for (var room : rooms) for (var s : room) {
                    int m = model.mcs(s);
                    check(m == altered.mcs(s), "no interference, fading or legacy margin in the decision");
                    if (rule == McsRule.FIXED_8) check(m == 8, "fixed 8 includes weak stations");
                    else {
                        if (m > 0) check(success(m, model.nominalDb(s), 11664) >= .9, "feasible");
                        for (int k = m + 1; k <= 11; k++)
                            check(success(k, model.nominalDb(s), 11664) < .9, "highest feasible");
                    }
                }
            }
            Sta weak = new Sta(0, 0, 0, AccessCategory.BE, 10, 135, true);
            var model = new EesmSinrModel(cfg.withTopology(1, 1, 1), new Sta[][]{{weak}});
            check(model.mcs(weak) == (rule == McsRule.FIXED_8 ? 8 : 0), "weak link is never removed");
        }
    }

    /** 同一终端的两种候选映射，四个槽等权。只查单包期望，不引入调度与重传。 */
    private static void exportMappingCheck(Path file) throws IOException {
        try (var out = Files.newBufferedWriter(file)) {
            out.write("rule,seed,sta,ac,snr_db,mcs,drop_db,rru_per,dru_per\n");
            for (var rule : List.of(McsRule.TARGET_PER, McsRule.FIXED_8)) {
                var base = SimulationConfig.defaults().withMcsRule(rule).withSigmaFsDb(0);
                for (int seed = 1; seed <= 30; seed++) {
                    var rooms = IndoorTopology.createRooms(base, seed);
                    var model = new EesmSinrModel(base, rooms);
                    for (int drop = 0; drop <= 12; drop += 2) {
                        var cfg = base.withInterference(.20, drop);
                        var forecast = new RuForecast(cfg, rooms, model);
                        forecast.update(0, new ChannelReport(cfg, seed));
                        for (var room : rooms) for (var s : room) {
                            double r = 0, d = 0;
                            for (int k = 0; k < 4; k++) {
                                r += (1 - forecast.success(RuMode.RRU, s, k)) / 4;
                                d += (1 - forecast.success(RuMode.DRU, s, k)) / 4;
                            }
                            if (drop == 0) near(r, d, 1e-12, "flat mapping parity");
                            out.write(rule + "," + seed + "," + s.id() + "," + s.ac() + "," + model.nominalDb(s)
                                    + "," + model.mcs(s) + "," + drop + "," + r + "," + d + "\n");
                        }
                    }
                }
            }
        }
    }

    public static void main(String[] args) throws IOException {
        runAll();
        if (args.length > 1) exportMappingCheck(Path.of(args[1]));
        try (var out = Files.newBufferedWriter(Path.of(args[0]))) {
            out.write("rule,seed,sta,ac,snr_db,mcs,per_ref,target_missed,below_mcs0,off_grid,capacity_packets,capacity_mbps,offered_mbps\n");
            for (var rule : List.of(McsRule.TARGET_PER, McsRule.FIXED_8)) {
                var cfg = SimulationConfig.defaults().withMcsRule(rule);
                for (int seed = 1; seed <= 30; seed++) {
                    var rooms = IndoorTopology.createRooms(cfg, seed);
                    var model = new EesmSinrModel(cfg, rooms);
                    for (var room : rooms) for (Sta s : room) {
                        int m = model.mcs(s);
                        double db = model.nominalDb(s);
                        int cap = model.capacityPackets(s);
                        double offered = s.ac().offeredRateMbps * (s.ac() == AccessCategory.VO ? 1 : cfg.loadScale());
                        double ok = success(m, db, REFERENCE_BITS);
                        out.write(rule + "," + seed + "," + s.id() + "," + s.ac() + "," + db + "," + m + ","
                                + (1-ok) + "," + (ok < 1-TARGET_PER) + "," + (success(0, db, REFERENCE_BITS) < 1-TARGET_PER)
                                + "," + outsideCurve(m, db) + "," + cap + "," + cap*s.ac().bits/(double)cfg.wifiCycleUs()
                                + "," + offered + "\n");
                    }
                }
            }
        }
    }
}
