package dru.fttr.sim;

public final class ReliabilityRisk {
    private ReliabilityRisk() {
    }

    public static double compute(double per, double stdSinrCandidate, double baseSinrDb, SimConfig config) {
        double perNorm = Math.min(per / config.perRef, 1.0);
        double stdNorm = Math.min(stdSinrCandidate / config.sigmaRefDb, 1.0);
        double weak = baseSinrDb < config.weakThresholdDb ? 1.0 : 0.0;
        return MathUtil.clip(0.4 * perNorm + 0.4 * stdNorm + 0.2 * weak, 0.0, 1.0);
    }
}
