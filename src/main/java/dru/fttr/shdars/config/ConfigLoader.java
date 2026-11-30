package dru.fttr.shdars.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * 外部化 .properties 配置加载器与五维实验扫描场景构造器（对齐第四章 configs/ 设计）。
 */
public final class ConfigLoader {
    public record ScenarioPoint(
            String suite,
            String name,
            String sweepParam,
            double sweepValue,
            SimulationConfig config) {}

    private ConfigLoader() {}

    public static SimulationConfig loadBaseConfig(Path propertiesPath) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(propertiesPath)) {
            props.load(reader);
        }
        return fromProperties(props, SimulationConfig.defaults());
    }

    public static SimulationConfig fromProperties(Properties props, SimulationConfig base) {
        return new SimulationConfig(
                getInt(props, "sim.cycles", base.cycles()),
                getInt(props, "sim.warmupCycles", base.warmupCycles()),
                getInt(props, "sim.wifiCycleUs", base.wifiCycleUs()),
                getInt(props, "sim.ponFrameUs", base.ponFrameUs()),
                getDouble(props, "sim.ponGuardUs", base.ponGuardUs()),
                getInt(props, "topology.sfuCount", base.sfuCount()),
                getInt(props, "topology.stasPerSfu", base.stasPerSfu()),
                getDouble(props, "topology.edgeStaRatio", base.edgeStaRatio()),
                getInt(props, "phy.subblockCount", base.subblockCount()),
                getInt(props, "phy.toneGroupsPerSubblock", base.toneGroupsPerSubblock()),
                getInt(props, "phy.spatialStreams", base.spatialStreams()),
                getDouble(props, "phy.staMaxTxDbm", base.staMaxTxDbm()),
                getBool(props, "phy.enableLpiPsdLimit", base.enableLpiPsdLimit()),
                getDouble(props, "phy.lpiPsdDbmPerMhz", base.lpiPsdDbmPerMhz()),
                getDouble(props, "phy.targetRssiDbm", base.targetRssiDbm()),
                getDouble(props, "channel.sigmaFsDb", base.sigmaFsDb()),
                getDouble(props, "channel.coherenceTimeMs", base.coherenceTimeMs()),
                getDouble(props, "channel.freqCorrelation", base.freqCorrelation()),
                getInt(props, "channel.csiDelayCycles", base.csiDelayCycles()),
                getDouble(props, "channel.csiNoiseStdDb", base.csiNoiseStdDb()),
                getDouble(props, "channel.obssInterferenceProb", base.obssInterferenceProb()),
                getDouble(props, "channel.obssInterferenceMinDb", base.obssInterferenceMinDb()),
                getDouble(props, "channel.obssInterferenceMaxDb", base.obssInterferenceMaxDb()),
                getDouble(props, "phy.druImplementationLossDb", base.druImplementationLossDb()),
                getDouble(props, "mac.druExtraPreambleUs", base.druExtraPreambleUs()),
                getBool(props, "mac.enableDynamicMcs", base.enableDynamicMcs()),
                getInt(props, "mac.fixedMcsIndex", base.fixedMcsIndex()),
                getInt(props, "mac.maxRetries", base.maxRetries()),
                getDouble(props, "scheduler.urgencyExponent", base.urgencyExponent()),
                getDouble(props, "scheduler.riskPenaltyScale", base.riskPenaltyScale()),
                getDouble(props, "scheduler.opticalBackpressureWeight", base.opticalBackpressureWeight()),
                getDouble(props, "scheduler.modeSwitchHysteresis", base.modeSwitchHysteresis()),
                getBool(props, "mac.idealBsr", base.idealBsr()),
                getDouble(props, "pon.upstreamGbps", base.ponUpstreamGbps()),
                getDouble(props, "pon.kappaScale", base.kappaScale()),
                getDouble(props, "traffic.loadScale", base.loadScale()));
    }

    public static List<ScenarioPoint> buildSuite(String suiteName, SimulationConfig base) {
        String normalized = suiteName.toLowerCase(Locale.ROOT);
        List<ScenarioPoint> points = new ArrayList<>();
        switch (normalized) {
            case "freq", "suite1" -> addFreqSweep(points, base);
            case "csi_obss", "suite2" -> addCsiObssSweep(points, base);
            case "edge_psd", "suite3" -> addEdgePsdSweep(points, base);
            case "scale_pon", "suite4" -> addScalePonSweep(points, base);
            case "ablation", "suite5" -> addAblationSuite(points, base);
            case "all" -> {
                addFreqSweep(points, base);
                addCsiObssSweep(points, base);
                addEdgePsdSweep(points, base);
                addScalePonSweep(points, base);
                addAblationSuite(points, base);
            }
            default -> throw new IllegalArgumentException("Unknown suite: " + suiteName);
        }
        return List.copyOf(points);
    }

    private static void addFreqSweep(List<ScenarioPoint> out, SimulationConfig base) {
        double[] sigmas = {0.0, 2.0, 4.0, 6.0, 8.0, 10.0};
        for (double sigma : sigmas) {
            SimulationConfig cfg = sigma == 0.0
                    ? base.withTopology(base.sfuCount(), base.stasPerSfu(), 0.0)
                            .withSigmaFsDb(0.0)
                            .withChannelDynamics(base.csiDelayCycles(), base.coherenceTimeMs(), 0.0)
                    : base.withSigmaFsDb(sigma);
            out.add(new ScenarioPoint(
                    "freq_selectivity",
                    String.format(Locale.ROOT, "sigma_%.0f", sigma),
                    "sigma_fs_db",
                    sigma,
                    cfg));
        }
    }

    private static void addCsiObssSweep(List<ScenarioPoint> out, SimulationConfig base) {
        double[] obssProbs = {0.0, 0.08, 0.16, 0.24, 0.32};
        for (double p : obssProbs) {
            int delay = p == 0.0 ? 0 : base.csiDelayCycles();
            double coh = p == 0.0 ? 100.0 : base.coherenceTimeMs();
            out.add(new ScenarioPoint(
                    "csi_aging_obss",
                    String.format(Locale.ROOT, "obss_%.2f", p),
                    "obss_prob",
                    p,
                    base.withChannelDynamics(delay, coh, p)));
        }
    }

    private static void addEdgePsdSweep(List<ScenarioPoint> out, SimulationConfig base) {
        double[] ratios = {0.0, 0.25, 0.50, 0.75, 1.0};
        for (double r : ratios) {
            out.add(new ScenarioPoint(
                    "psd_edge_ratio",
                    String.format(Locale.ROOT, "edge_%03d", (int) Math.round(r * 100)),
                    "edge_sta_ratio",
                    r,
                    base.withTopology(base.sfuCount(), base.stasPerSfu(), r)));
        }
    }

    private static void addScalePonSweep(List<ScenarioPoint> out, SimulationConfig base) {
        int[] stas = {4, 8, 12, 16, 20};
        for (int n : stas) {
            out.add(new ScenarioPoint(
                    "scale_pon_load",
                    String.format(Locale.ROOT, "sta_%02d_pon2p5g", n),
                    "stas_per_sfu",
                    n,
                    base.withTopology(base.sfuCount(), n, base.edgeStaRatio()).withPonAndLoad(2.5, base.loadScale())));
        }
    }

    private static void addAblationSuite(List<ScenarioPoint> out, SimulationConfig base) {
        out.add(new ScenarioPoint("bandwidth_ablation", "bw80_dyn_mcs", "variant_id", 1.0,
                base.withAblation(1, true, 7, true).withPonAndLoad(2.5, 0.50)));
        out.add(new ScenarioPoint("bandwidth_ablation", "bw160_dyn_mcs", "variant_id", 2.0,
                base.withAblation(2, true, 7, true).withPonAndLoad(2.5, 0.85)));
        out.add(new ScenarioPoint("bandwidth_ablation", "bw160_fix_mcs7", "variant_id", 3.0,
                base.withAblation(2, false, 7, true).withPonAndLoad(2.5, 0.85)));
        out.add(new ScenarioPoint("bandwidth_ablation", "bw160_pon10g", "variant_id", 4.0,
                base.withAblation(2, true, 7, true).withPonAndLoad(10.0, 0.85)));
    }

    private static int getInt(Properties p, String key, int def) {
        String v = p.getProperty(key);
        return v == null ? def : Integer.parseInt(v.trim());
    }

    private static double getDouble(Properties p, String key, double def) {
        String v = p.getProperty(key);
        return v == null ? def : Double.parseDouble(v.trim());
    }

    private static boolean getBool(Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }
}
