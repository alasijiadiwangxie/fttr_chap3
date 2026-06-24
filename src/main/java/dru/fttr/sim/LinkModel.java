package dru.fttr.sim;

public final class LinkModel {
    private LinkModel() {
    }

    public static double effectiveSinr(ResourceMode mode, double[] sinr, double[] mask, SimConfig config) {
        return effectiveSinr(mode, 0, sinr, mask, config);
    }

    public static double effectiveSinr(ResourceMode mode, int ruSize, double[] sinr, double[] mask, SimConfig config) {
        double mean = MathUtil.weightedMean(sinr, mask);
        double std = MathUtil.weightedStd(sinr, mask);
        if (mode == ResourceMode.DRU) {
            return mean - config.rhoDru * std + druPowerGainDb(ruSize) - config.druPenaltyDb;
        }
        return mean - config.rhoRru * std;
    }

    public static double successProbability(double effectiveSinrDb, SimConfig config) {
        double exponent = -(effectiveSinrDb - config.mcsThresholdDb) / config.sigmoidSlopeDb;
        return 1.0 / (1.0 + Math.exp(exponent));
    }

    public static double actualReliabilitySinr(ResourceMode mode, double effectiveSinrDb, SimConfig config) {
        return rruDensityAdjustedSinr(mode, effectiveSinrDb, config);
    }

    public static double predictedReliabilitySinr(ResourceMode mode, double effectiveSinrDb, SimConfig config) {
        return rruDensityAdjustedSinr(mode, effectiveSinrDb, config);
    }

    private static double rruDensityAdjustedSinr(ResourceMode mode, double effectiveSinrDb, SimConfig config) {
        if (mode != ResourceMode.RRU) {
            return effectiveSinrDb;
        }
        int extraStaPerSfu = Math.max(0, config.staPerSfu - 4);
        return effectiveSinrDb - extraStaPerSfu * config.rruDensityPenaltyDbPerExtraSta;
    }

    public static double theoreticalBits(int ruSize, SimConfig config) {
        return config.fullRate80Bps * (ResourceMask.equivBins(ruSize) / config.totalTones80)
                * config.wifiCycleSeconds;
    }

    public static double expectedServedBits(ResourceMode mode, double rawBits, double pSucc, SimConfig config) {
        double overhead = mode == ResourceMode.DRU ? config.druOverheadRatio : 0.0;
        return rawBits * pSucc * (1.0 - overhead);
    }

    public static double actualCapacityBits(ResourceMode mode, double rawBits, SimConfig config) {
        double overhead = mode == ResourceMode.DRU ? config.druOverheadRatio : 0.0;
        return rawBits * (1.0 - overhead);
    }

    public static double druPowerGainDb(int ruSize) {
        switch (ruSize) {
            case 26:
                return 3.0;
            case 52:
                return 2.2;
            case 106:
                return 1.6;
            case 242:
                return 1.0;
            case 484:
                return 0.5;
            default:
                return 0.0;
        }
    }
}
