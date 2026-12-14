package dru.fttr.shdars.config;

import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.mac.UlTbPpduTiming;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.Properties;

/** 第三章的实验变量。配置文件、场景和快照共用同一组键。 */
public final class SimulationConfig {
    public enum McsRule { TARGET_PER, FIXED_8, LEGACY }
    private final McsRule mcsRule;
    public enum SinrMapping { EESM, CESM, RBIR }

    private final SinrMapping sinrMapping;
    private final Properties values;
    private final int cycles;
    private final int warmupCycles;
    private final int wifiCycleUs;
    private final int ponFrameUs;
    private final double ponGuardUs;
    private final int sfuCount;
    private final int stasPerSfu;
    private final double edgeStaRatio;
    private final int subblockCount;
    private final int spatialStreams;
    private final double staMaxTxDbm;
    private final double targetRssiDbm;
    private final double mcsMarginDb;
    private final double sigmaFsDb;
    private final double coherenceTimeMs;
    private final double freqCorrelation;
    private final double obssInterferenceProb;
    private final double obssDropDb;
    private final int obssMask;
    private final int maxRetries;
    private final double ponUpstreamGbps;
    private final double loadScale;
    private final int[] packetBits = new int[AccessCategory.ORDER.length];

    SimulationConfig(Properties values) {
        this.values = new Properties();
        this.values.putAll(values);
        sinrMapping = SinrMapping.valueOf(values.getProperty("phy.sinrMapping").trim());
        mcsRule = McsRule.valueOf(values.getProperty("phy.mcsRule").trim());
        require((sinrMapping == SinrMapping.RBIR) == (mcsRule != McsRule.LEGACY),
                "RBIR uses TARGET_PER or FIXED_8; EESM/CESM require LEGACY");
        cycles = integer("sim.cycles");
        warmupCycles = integer("sim.warmupCycles");
        wifiCycleUs = integer("sim.wifiCycleUs");
        ponFrameUs = integer("sim.ponFrameUs");
        ponGuardUs = number("sim.ponGuardUs");
        sfuCount = integer("topology.sfuCount");
        stasPerSfu = integer("topology.stasPerSfu");
        edgeStaRatio = number("topology.edgeStaRatio");
        subblockCount = integer("phy.subblockCount");
        spatialStreams = integer("phy.spatialStreams");
        staMaxTxDbm = number("phy.staMaxTxDbm");
        targetRssiDbm = number("phy.targetRssiDbm");
        mcsMarginDb = number("phy.mcsMarginDb");
        sigmaFsDb = number("channel.sigmaFsDb");
        coherenceTimeMs = number("channel.coherenceTimeMs");
        freqCorrelation = number("channel.freqCorrelation");
        obssInterferenceProb = number("channel.obssInterferenceProb");
        obssDropDb = number("channel.obssDropDb");
        obssMask = integer("channel.obssMask");
        maxRetries = integer("mac.maxRetries");
        ponUpstreamGbps = number("pon.upstreamGbps");
        loadScale = number("traffic.loadScale");
        for (AccessCategory ac : AccessCategory.ORDER) {
            String key = "traffic.packetBytes." + ac;
            packetBits[ac.ordinal()] = values.containsKey(key) ? Math.multiplyExact(8, integer(key)) : ac.bits;
            require(packetBits[ac.ordinal()] > 0, "empty payload");
        }

        require(warmupCycles() >= 0 && cycles() > warmupCycles(), "cycles must exceed non-negative warmup");
        require(wifiCycleUs() > 0 && ponFrameUs() > 0 && wifiCycleUs() % ponFrameUs() == 0,
                "wifiCycleUs must be a positive multiple of ponFrameUs");
        require(ponGuardUs() >= 0 && ponGuardUs() < ponFrameUs(), "invalid guard time");
        require(sfuCount() > 0 && stasPerSfu() > 0 && stasPerSfu() <= 63, "invalid topology");
        require(edgeStaRatio() >= 0 && edgeStaRatio() <= 1, "invalid edge ratio");
        require(subblockCount() == 1 || subblockCount() == 2, "use one or two 80 MHz subblocks");
        require(obssMask >= -1 && obssMask < (1 << (4 * subblockCount)), "OBSS mask outside configured band");
        require(spatialStreams() > 0 && spatialStreams() <= 2, "use one or two streams for DRU comparison");
        require(mcsMarginDb() >= 0, "invalid link budget");
        require(sigmaFsDb() >= 0 && coherenceTimeMs() > 0, "invalid fading parameters");
        require(freqCorrelation() >= 0 && freqCorrelation() <= 1, "invalid frequency correlation");
        require(obssInterferenceProb() >= 0 && obssInterferenceProb() <= 1 && obssDropDb() >= 0,
                "invalid interference probability or attenuation");
        require(maxRetries() >= 0 && loadScale() >= 0, "negative retries or load");
        double lineRate = ponUpstreamGbps() * 1000;
        for (int bits : packetBits) {
            require(lineRate > 0 && Math.floor(ponFrameUs() * lineRate) - Math.ceil(ponGuardUs() * lineRate)
                    >= bits, "PON frame cannot carry a full packet after guard");
        }
        require(UlTbPpduTiming.availableDataSymbols(this) > 0, "no time for payload");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    private int integer(String key) {
        return Integer.parseInt(values.getProperty(key).trim());
    }

    private double number(String key) {
        double value = Double.parseDouble(values.getProperty(key).trim());
        require(Double.isFinite(value), "non-finite " + key);
        return value;
    }

    public static SimulationConfig defaults() { return ConfigLoader.defaults(); }

    public McsRule mcsRule() { return mcsRule; }
    public SinrMapping sinrMapping() { return sinrMapping; }
    public int cycles() { return cycles; }
    public int warmupCycles() { return warmupCycles; }
    public int wifiCycleUs() { return wifiCycleUs; }
    public int ponFrameUs() { return ponFrameUs; }
    public double ponGuardUs() { return ponGuardUs; }
    public int sfuCount() { return sfuCount; }
    public int stasPerSfu() { return stasPerSfu; }
    public double edgeStaRatio() { return edgeStaRatio; }
    public int subblockCount() { return subblockCount; }
    public int spatialStreams() { return spatialStreams; }
    public double staMaxTxDbm() { return staMaxTxDbm; }
    public double targetRssiDbm() { return targetRssiDbm; }
    public double mcsMarginDb() { return mcsMarginDb; }
    public double sigmaFsDb() { return sigmaFsDb; }
    public double coherenceTimeMs() { return coherenceTimeMs; }
    public double freqCorrelation() { return freqCorrelation; }
    public double obssInterferenceProb() { return obssInterferenceProb; }
    public double obssDropDb() { return obssDropDb; }
    public int obssMask() { return obssMask; }
    public int maxRetries() { return maxRetries; }
    public double ponUpstreamGbps() { return ponUpstreamGbps; }
    public double loadScale() { return loadScale; }
    public int packetBits(AccessCategory ac) { return packetBits[ac.ordinal()]; }

    /** 固定业务包长由同一份配置传给发送端、光侧预算和统计账本。 */
    public SimulationConfig withPacketBytes(int... lengths) {
        require(lengths.length == AccessCategory.ORDER.length, "one packet length per AC");
        Properties p = new Properties();
        p.putAll(values);
        for (AccessCategory ac : AccessCategory.ORDER)
            p.setProperty("traffic.packetBytes." + ac, Integer.toString(lengths[ac.ordinal()]));
        return new SimulationConfig(p);
    }
    public int toneGroupsPerSubblock() { return RuTree80MHz.TONE_GROUPS; }
    public int totalToneGroups() { return subblockCount() * toneGroupsPerSubblock(); }
    public int totalStations() { return Math.multiplyExact(sfuCount(), stasPerSfu()); }
    public long measurementStartUs() { return (long) warmupCycles() * wifiCycleUs(); }
    public long measurementEndUs() { return (long) cycles() * wifiCycleUs(); }

    public boolean inWindow(long timeUs) {
        return timeUs >= measurementStartUs() && timeUs < measurementEndUs();
    }

    public SimulationConfig withOverrides(Properties changes) {
        Properties copy = new Properties();
        copy.putAll(values);
        for (String key : changes.stringPropertyNames()) {
            require(values.containsKey(key), "unknown parameter " + key);
            copy.setProperty(key, changes.getProperty(key));
        }
        return new SimulationConfig(copy);
    }

    public SimulationConfig withHorizon(int cycles, int warmup) {
        Properties p = new Properties();
        p.setProperty("sim.cycles", Integer.toString(cycles));
        p.setProperty("sim.warmupCycles", Integer.toString(warmup));
        return withOverrides(p);
    }

    public SimulationConfig withTopology(int sfus, int stations, double edge) {
        Properties p = new Properties();
        p.setProperty("topology.sfuCount", Integer.toString(sfus));
        p.setProperty("topology.stasPerSfu", Integer.toString(stations));
        p.setProperty("topology.edgeStaRatio", Double.toString(edge));
        return withOverrides(p);
    }

    public SimulationConfig withMapping(SinrMapping mapping) {
        Properties p = new Properties();
        p.setProperty("phy.sinrMapping", mapping.name());
        if (mapping != SinrMapping.RBIR) p.setProperty("phy.mcsRule", McsRule.LEGACY.name());
        else if (mcsRule == McsRule.LEGACY) p.setProperty("phy.mcsRule", McsRule.TARGET_PER.name());
        return withOverrides(p);
    }

    public SimulationConfig withMcsRule(McsRule rule) {
        Properties p = new Properties();
        p.setProperty("phy.mcsRule", rule.name());
        return withOverrides(p);
    }

    public SimulationConfig withSigmaFsDb(double sigma) {
        Properties p = new Properties();
        p.setProperty("channel.sigmaFsDb", Double.toString(sigma));
        return withOverrides(p);
    }

    public SimulationConfig withInterference(double probability, double dropDb) {
        Properties p = new Properties();
        p.setProperty("channel.obssMask", "-1");
        p.setProperty("channel.obssInterferenceProb", Double.toString(probability));
        p.setProperty("channel.obssDropDb", Double.toString(dropDb));
        return withOverrides(p);
    }

    public SimulationConfig withFixedInterference(int mask, double dropDb) {
        require(mask >= 0, "fixed interference requires a non-negative mask");
        Properties p = new Properties();
        p.setProperty("channel.obssMask", Integer.toString(mask));
        p.setProperty("channel.obssInterferenceProb", "0");
        p.setProperty("channel.obssDropDb", Double.toString(dropDb));
        return withOverrides(p);
    }

    public SimulationConfig withPonAndLoad(double gbps, double load) {
        Properties p = new Properties();
        p.setProperty("pon.upstreamGbps", Double.toString(gbps));
        p.setProperty("traffic.loadScale", Double.toString(load));
        return withOverrides(p);
    }

    public String toJsonObject() {
        return values.stringPropertyNames().stream().sorted()
                .map(k -> "\"" + k + "\":" + (k.equals("phy.sinrMapping") || k.equals("phy.mcsRule")
                        ? "\"" + values.getProperty(k).trim() + "\"" : number(k)))
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }
}
