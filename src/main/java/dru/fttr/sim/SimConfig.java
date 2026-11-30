package dru.fttr.sim;

public final class SimConfig {
    public final int sfuCount;
    public final int staPerSfu;
    public final int mcs;
    public final int totalTones80;
    public final int binsPerSubblock;
    public final int subblockCount;
    public final int cycles;
    public final int warmupCycles;
    public final int seeds;
    public final double wifiCycleSeconds;
    public final double ponCycleSeconds;
    public final double ponUpstreamRateBps;
    public final double fullRate80Bps;
    public final double sigmaFsDb;
    public final double rhoRru;
    public final double rhoDru;
    public final double druPenaltyDb;
    public final double druOverheadRatio;
    public final double sigmoidSlopeDb;
    public final double mcsThresholdDb;
    public final double perRef;
    public final double sigmaRefDb;
    public final double weakThresholdDb;
    public final double riskWeight;
    public final double commonFadingShare;
    public final double csiErrorStdDb;
    public final double rruDensityPenaltyDbPerExtraSta;
    public final double modeSwitchMarginRatio;
    public final double trafficLoadScale;

    private SimConfig(
            int sfuCount,
            int staPerSfu,
            int mcs,
            int totalTones80,
            int binsPerSubblock,
            int subblockCount,
            int cycles,
            int warmupCycles,
            int seeds,
            double wifiCycleSeconds,
            double ponCycleSeconds,
            double ponUpstreamRateBps,
            double fullRate80Bps,
            double sigmaFsDb,
            double rhoRru,
            double rhoDru,
            double druPenaltyDb,
            double druOverheadRatio,
            double sigmoidSlopeDb,
            double mcsThresholdDb,
            double perRef,
            double sigmaRefDb,
            double weakThresholdDb,
            double riskWeight,
            double commonFadingShare,
            double csiErrorStdDb,
            double rruDensityPenaltyDbPerExtraSta,
            double modeSwitchMarginRatio,
            double trafficLoadScale) {
        this.sfuCount = sfuCount;
        this.staPerSfu = staPerSfu;
        this.mcs = mcs;
        this.totalTones80 = totalTones80;
        this.binsPerSubblock = binsPerSubblock;
        this.subblockCount = subblockCount;
        this.cycles = cycles;
        this.warmupCycles = warmupCycles;
        this.seeds = seeds;
        this.wifiCycleSeconds = wifiCycleSeconds;
        this.ponCycleSeconds = ponCycleSeconds;
        this.ponUpstreamRateBps = ponUpstreamRateBps;
        this.fullRate80Bps = fullRate80Bps;
        this.sigmaFsDb = sigmaFsDb;
        this.rhoRru = rhoRru;
        this.rhoDru = rhoDru;
        this.druPenaltyDb = druPenaltyDb;
        this.druOverheadRatio = druOverheadRatio;
        this.sigmoidSlopeDb = sigmoidSlopeDb;
        this.mcsThresholdDb = mcsThresholdDb;
        this.perRef = perRef;
        this.sigmaRefDb = sigmaRefDb;
        this.weakThresholdDb = weakThresholdDb;
        this.riskWeight = riskWeight;
        this.commonFadingShare = commonFadingShare;
        this.csiErrorStdDb = csiErrorStdDb;
        this.rruDensityPenaltyDbPerExtraSta = rruDensityPenaltyDbPerExtraSta;
        this.modeSwitchMarginRatio = modeSwitchMarginRatio;
        this.trafficLoadScale = trafficLoadScale;
    }

    public static SimConfig defaults() {
        return new SimConfig(
                8,
                8,
                8,
                36,
                36,
                1,
                10_000,
                1_000,
                20,
                0.001,
                0.000125,
                10_000_000_000.0,
                1.2e9,
                0.0,
                0.4,
                0.24,
                0.95,
                0.02,
                2.2,
                19.0,
                0.2,
                10.0,
                18.0,
                0.5,
                0.7,
                2.0,
                0.35,
                0.06,
                1.0);
    }

    public SimConfig withSigmaFsDb(double sigmaFsDb) {
        return copy(sigmaFsDb, cycles, warmupCycles, seeds);
    }

    public SimConfig withCycles(int cycles, int warmupCycles) {
        return copy(sigmaFsDb, cycles, warmupCycles, seeds);
    }

    public SimConfig withSeeds(int seeds) {
        return copy(sigmaFsDb, cycles, warmupCycles, seeds);
    }

    public SimConfig withStaPerSfu(int staPerSfu) {
        return new SimConfig(
                sfuCount, staPerSfu, mcs, totalTones80, binsPerSubblock, subblockCount,
                cycles, warmupCycles, seeds, wifiCycleSeconds, ponCycleSeconds, ponUpstreamRateBps,
                fullRate80Bps,
                sigmaFsDb, rhoRru, rhoDru, druPenaltyDb, druOverheadRatio,
                sigmoidSlopeDb, mcsThresholdDb, perRef, sigmaRefDb, weakThresholdDb, riskWeight,
                commonFadingShare, csiErrorStdDb, rruDensityPenaltyDbPerExtraSta,
                modeSwitchMarginRatio, trafficLoadScale);
    }

    public SimConfig withSfuCount(int sfuCount) {
        return new SimConfig(
                sfuCount, staPerSfu, mcs, totalTones80, binsPerSubblock, subblockCount,
                cycles, warmupCycles, seeds, wifiCycleSeconds, ponCycleSeconds, ponUpstreamRateBps,
                fullRate80Bps,
                sigmaFsDb, rhoRru, rhoDru, druPenaltyDb, druOverheadRatio,
                sigmoidSlopeDb, mcsThresholdDb, perRef, sigmaRefDb, weakThresholdDb, riskWeight,
                commonFadingShare, csiErrorStdDb, rruDensityPenaltyDbPerExtraSta,
                modeSwitchMarginRatio, trafficLoadScale);
    }

    public SimConfig withTrafficLoadScale(double trafficLoadScale) {
        if (trafficLoadScale < 0.0) {
            throw new IllegalArgumentException("trafficLoadScale must be non-negative");
        }
        return new SimConfig(
                sfuCount, staPerSfu, mcs, totalTones80, binsPerSubblock, subblockCount,
                cycles, warmupCycles, seeds, wifiCycleSeconds, ponCycleSeconds, ponUpstreamRateBps,
                fullRate80Bps,
                sigmaFsDb, rhoRru, rhoDru, druPenaltyDb, druOverheadRatio,
                sigmoidSlopeDb, mcsThresholdDb, perRef, sigmaRefDb, weakThresholdDb, riskWeight,
                commonFadingShare, csiErrorStdDb, rruDensityPenaltyDbPerExtraSta,
                modeSwitchMarginRatio, trafficLoadScale);
    }

    public SimConfig withPonUpstreamRateBps(double ponUpstreamRateBps) {
        if (ponUpstreamRateBps <= 0.0) {
            throw new IllegalArgumentException("ponUpstreamRateBps must be positive");
        }
        return new SimConfig(
                sfuCount, staPerSfu, mcs, totalTones80, binsPerSubblock, subblockCount,
                cycles, warmupCycles, seeds, wifiCycleSeconds, ponCycleSeconds, ponUpstreamRateBps,
                fullRate80Bps,
                sigmaFsDb, rhoRru, rhoDru, druPenaltyDb, druOverheadRatio,
                sigmoidSlopeDb, mcsThresholdDb, perRef, sigmaRefDb, weakThresholdDb, riskWeight,
                commonFadingShare, csiErrorStdDb, rruDensityPenaltyDbPerExtraSta,
                modeSwitchMarginRatio, trafficLoadScale);
    }

    public double ponBudgetBitsPerWifiCycle() {
        return ponUpstreamRateBps * wifiCycleSeconds;
    }

    private SimConfig copy(double sigmaFsDb, int cycles, int warmupCycles, int seeds) {
        return new SimConfig(
                sfuCount, staPerSfu, mcs, totalTones80, binsPerSubblock, subblockCount,
                cycles, warmupCycles, seeds, wifiCycleSeconds, ponCycleSeconds, ponUpstreamRateBps,
                fullRate80Bps,
                sigmaFsDb, rhoRru, rhoDru, druPenaltyDb, druOverheadRatio,
                sigmoidSlopeDb, mcsThresholdDb, perRef, sigmaRefDb, weakThresholdDb, riskWeight,
                commonFadingShare, csiErrorStdDb, rruDensityPenaltyDbPerExtraSta,
                modeSwitchMarginRatio, trafficLoadScale);
    }
}
