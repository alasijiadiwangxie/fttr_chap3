package dru.fttr.shdars.config;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** 同一个基准点派生单变量扫描，零干扰点同样保留拓扑、负载与信道设置。 */
public final class ConfigLoader {
    public record ScenarioPoint(String suite, String name, String sweepParam,
                                double sweepValue, SimulationConfig config) {}

    private static final String DEFAULT_FILE = "shdars-default.properties";

    private ConfigLoader() {}

    static SimulationConfig defaults() {
        try (var stream = ConfigLoader.class.getResourceAsStream("/" + DEFAULT_FILE);
             Reader reader = stream == null ? Files.newBufferedReader(Path.of("configs", DEFAULT_FILE))
                     : new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8)) {
            Properties props = new Properties();
            props.load(reader);
            return new SimulationConfig(props);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static SimulationConfig loadBaseConfig(Path propertiesPath) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(propertiesPath)) {
            props.load(reader);
        }
        return SimulationConfig.defaults().withOverrides(props);
    }

    public static List<ScenarioPoint> buildSuite(String suite, SimulationConfig base) {
        List<ScenarioPoint> points = new ArrayList<>();
        if (suite.equals("study")) {
            if (base.subblockCount() != 2 || base.sinrMapping() != SimulationConfig.SinrMapping.RBIR)
                throw new IllegalArgumentException("study requires RBIR and two subblocks");
            for (var rule : List.of(SimulationConfig.McsRule.TARGET_PER, SimulationConfig.McsRule.FIXED_8)) {
                var reference = base.withMcsRule(rule).withSigmaFsDb(0);
                String id = rule == SimulationConfig.McsRule.FIXED_8 ? "_fixed8" : "";
                for (int sigma = 0; sigma <= 8; sigma += 2)
                    points.add(new ScenarioPoint("fading"+id, "sigma_"+sigma, "channel.sigmaFsDb", sigma,
                            reference.withInterference(0, 0).withSigmaFsDb(sigma)));
                for (int db = 0; db <= 12; db += 2)
                    points.add(new ScenarioPoint("strength"+id, "drop_"+db, "channel.obssDropDb", db,
                            reference.withInterference(base.obssInterferenceProb(), db)));
                // 第一子块固定最低一段受扰，第二子块从最低频段开始依次增加。
                for (int n = 0; n <= 4; n++) {
                    int mask = 1 | (((1 << n) - 1) << 4);
                    points.add(new ScenarioPoint("blocks"+id, "hits_"+n, "second_block_hits", n,
                            reference.withFixedInterference(mask, base.obssDropDb())));
                }
                for (double rate : new double[]{2.5,5,7.5,10})
                    points.add(new ScenarioPoint("capacity"+id, "pon_"+rate, "pon.upstreamGbps", rate,
                            reference.withPonAndLoad(rate, base.loadScale())));
                Properties single = new Properties();
                single.setProperty("phy.subblockCount", "1");
                points.add(new ScenarioPoint("single"+id, "single_80", "phy.subblockCount", 1,
                        reference.withFixedInterference(1, base.obssDropDb()).withOverrides(single)));
            }
            return List.copyOf(points);
        }
        if (suite.equals("interference") || suite.equals("all")) {
            for (int i = 0; i <= 5; i++) {
                double p = i / 10.0;
                points.add(new ScenarioPoint("interference", "prob_" + p, "channel.obssInterferenceProb",
                        p, base.withInterference(p, base.obssDropDb())));
            }
        }
        for (String sweep : List.of("strength", "cesm")) {
            if (!suite.equals(sweep) && !suite.equals("all")) continue;
            SimulationConfig link = sweep.equals("cesm") ? base.withMapping(SimulationConfig.SinrMapping.CESM) : base;
            for (int db = 0; db <= 12; db += 2) {
                points.add(new ScenarioPoint(sweep, "drop_" + db, "channel.obssDropDb",
                        db, link.withInterference(base.obssInterferenceProb(), db)));
            }
        }
        if (suite.equals("capacity") || suite.equals("all")) {
            for (double rate : new double[]{2.5, 5, 7.5, 10}) {
                points.add(new ScenarioPoint("capacity", "pon_" + rate, "pon.upstreamGbps",
                        rate, base.withPonAndLoad(rate, base.loadScale())));
            }
        }
        if (suite.equals("base")) {
            points.add(new ScenarioPoint("base", "base", "channel.obssInterferenceProb",
                    base.obssInterferenceProb(), base));
        }
        if (points.isEmpty()) throw new IllegalArgumentException("Unknown suite: " + suite);
        return List.copyOf(points);
    }
}
