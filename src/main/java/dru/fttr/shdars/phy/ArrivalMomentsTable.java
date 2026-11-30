package dru.fttr.shdars.phy;

/**
 * 在高斯有效 SINR 残差不确定度下，对 LDPC 码块成功概率的一阶均值与二阶方差数值积分查表器。
 */
public final class ArrivalMomentsTable {
    public static final double LDPC_SLOPE_DB = 0.85;
    private static final double MARGIN_STEP = 0.1;
    private static final int MAX_MARGIN = 50;
    private static final int GRID_POINTS = 1 + (int) (2 * MAX_MARGIN / MARGIN_STEP);

    public record DecodeMoments(double meanProb, double probVariance, double conditionalBinomialVar) {}

    private final double[] meanCurve;
    private final double[] secondMomentCurve;

    public ArrivalMomentsTable(double uncertaintyStdDb) {
        this.meanCurve = new double[GRID_POINTS];
        this.secondMomentCurve = new double[GRID_POINTS];
        for (int i = 0; i < GRID_POINTS; i++) {
            double marginDb = i * MARGIN_STEP - MAX_MARGIN;
            DecodeMoments m = integrateSimpson(marginDb, uncertaintyStdDb, 128);
            meanCurve[i] = m.meanProb();
            secondMomentCurve[i] = m.probVariance() + m.meanProb() * m.meanProb();
        }
    }

    public double meanProbability(double marginDb) {
        return interpolate(meanCurve, marginDb, 0.0, 1.0);
    }

    public DecodeMoments lookupMoments(double marginDb) {
        double p = meanProbability(marginDb);
        double p2 = interpolate(secondMomentCurve, marginDb, 0.0, 1.0);
        return new DecodeMoments(p, Math.max(0.0, p2 - p * p), Math.max(0.0, p - p2));
    }

    public static double totalPacketVariance(int scheduledPackets, DecodeMoments moments) {
        if (scheduledPackets <= 0) {
            return 0.0;
        }
        return scheduledPackets * moments.conditionalBinomialVar()
                + (double) scheduledPackets * scheduledPackets * moments.probVariance();
    }

    public static DecodeMoments integrateSimpson(double marginDb, double stdDb, int intervals) {
        if (stdDb <= 1e-9) {
            double p = logisticSuccess(marginDb);
            return new DecodeMoments(p, 0.0, p * (1.0 - p));
        }
        double sumP = 0.0;
        double sumP2 = 0.0;
        double step = 16.0 / intervals;
        for (int i = 0; i <= intervals; i++) {
            double z = -8.0 + i * step;
            int simpsonWeight = (i == 0 || i == intervals) ? 1 : ((i & 1) == 0 ? 2 : 4);
            double w = simpsonWeight * Math.exp(-0.5 * z * z);
            double s = logisticSuccess(marginDb + stdDb * z);
            sumP += w * s;
            sumP2 += w * s * s;
        }
        double norm = step / (3.0 * Math.sqrt(2.0 * Math.PI));
        sumP *= norm;
        sumP2 *= norm;
        return new DecodeMoments(sumP, Math.max(0.0, sumP2 - sumP * sumP), Math.max(0.0, sumP - sumP2));
    }

    public static double logisticSuccess(double marginDb) {
        return 1.0 / (1.0 + Math.exp(-marginDb / LDPC_SLOPE_DB));
    }

    private static double interpolate(double[] table, double marginDb, double lowVal, double highVal) {
        if (marginDb <= -MAX_MARGIN) {
            return lowVal;
        }
        if (marginDb >= MAX_MARGIN) {
            return highVal;
        }
        double pos = (marginDb + MAX_MARGIN) / MARGIN_STEP;
        int idx = (int) pos;
        if (idx >= table.length - 1) {
            return highVal;
        }
        return table[idx] + (pos - idx) * (table[idx + 1] - table[idx]);
    }
}
