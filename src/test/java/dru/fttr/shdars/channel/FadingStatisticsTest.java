package dru.fttr.shdars.channel;

import dru.fttr.shdars.config.SimulationConfig;

import java.util.Arrays;
import java.util.Locale;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

/** 基于线性增益输出反算 dB 统计量，独立检查信道演化与单周期 CSI。 */
public final class FadingStatisticsTest {
    private FadingStatisticsTest() {}

    public static void main(String[] args) {
        runAll();
        System.out.println("[PASS] fading statistics, reproducibility and delayed CSI");
    }

    public static void runAll() {
        SimulationConfig base = SimulationConfig.defaults().withTopology(1, 4, 0.5);
        check(base.subblockCount() == 2, "two independent subblocks required for this test");
        for (int sigma : new int[]{0, 2, 4, 6, 8}) {
            SimulationConfig cfg = base.withSigmaFsDb(sigma);
            verifyDelayedReplay(cfg);
            if (sigma > 0) verifyStatistics(cfg);
        }
    }

    private static void verifyDelayedReplay(SimulationConfig cfg) {
        ChannelTruth truth = new ChannelTruth(cfg, 317, 1);
        ChannelTruth replay = new ChannelTruth(cfg, 317);
        ChannelReport report = new ChannelReport(cfg, 317);
        double[][] previous = new double[cfg.totalStations()][cfg.totalToneGroups()];
        double alpha = expectedAlpha(cfg);
        for (int t = 0; t < 64; t++) {
            truth.advanceToCycle(t);
            replay.advanceToCycle(t);
            report.observeCycle(t, truth);
            for (int s = 0; s < cfg.totalStations(); s++) {
                double[] gain = truth.actualLinearGain()[s];
                check(Arrays.equals(gain, replay.actualLinearGain()[s]), "same-seed replay must be exact");
                if (t > 0) {
                    check(truth.effectiveAgeCycles(t) == 1, "one-cycle CSI age");
                    check(Arrays.equals(previous[s], truth.staleFadingDb(t)[s]), "CSI must come from t-1");
                }
                for (int g = 0; g < gain.length; g++) {
                    if (cfg.sigmaFsDb() == 0) near(1, gain[g], 0, "flat channel gain");
                    if (t > 0) {
                        double reportedDb = 10 * Math.log10(report.reportedLinearGain()[s][g]);
                        near(alpha * previous[s][g], reportedDb, 1e-11, "conditional mean from t-1 only");
                    }
                }
                // 在下一次 advance 前保存无延迟重放信道的快照，避免对环形历史作自比较。
                System.arraycopy(replay.staleFadingDb(t)[s], 0, previous[s], 0, gain.length);
            }
        }
    }

    private static void verifyStatistics(SimulationConfig cfg) {
        int width = cfg.toneGroupsPerSubblock();
        Pairs frequency = new Pairs(), time = new Pairs(), blocks = new Pairs(), boundary = new Pairs();
        for (int seed = 1; seed <= 8; seed++) {
            ChannelTruth truth = new ChannelTruth(cfg, seed);
            double[][] previous = new double[cfg.totalStations()][cfg.totalToneGroups()];
            for (int t = 0; t < 320; t++) {
                truth.advanceToCycle(t);
                for (int s = 0; s < cfg.totalStations(); s++) {
                    double[] current = truth.actualLinearGain()[s];
                    double[] db = previous[s];
                    for (int g = 0; g < current.length; g++) {
                        double value = 10 * Math.log10(current[g]);
                        if (t > 0) time.add(db[g], value);
                        db[g] = value;
                        if (g % width > 0) frequency.add(db[g - 1], value);
                        if (g >= width) blocks.add(db[g - width], value);
                    }
                    boundary.add(db[width - 1], db[width]);
                }
            }
        }
        double sigma = cfg.sigmaFsDb();
        // 相邻样本有相关性，容差按独立信道实现和整块统计留余量，边界每块只有一对。
        near(0, time.mean(), 0.05 * sigma, "dB mean");
        near(sigma, time.std(), 0.025 * sigma, "dB standard deviation");
        near(cfg.freqCorrelation(), frequency.correlation(), 0.01, "adjacent within-block groups");
        near(expectedAlpha(cfg), time.correlation(), 0.01, "successive cycles");
        near(0, blocks.correlation(), 0.05, "matching groups on separate blocks");
        near(0, boundary.correlation(), 0.1, "restart at 80 MHz boundary");
        System.out.printf(Locale.ROOT,
                "sigma %.0f dB: mean %.5f, std %.5f, frequency %.5f, time %.5f, cross %.5f, boundary %.5f%n",
                sigma, time.mean(), time.std(), frequency.correlation(), time.correlation(),
                blocks.correlation(), boundary.correlation());
    }

    private static double expectedAlpha(SimulationConfig cfg) {
        return Math.exp(-cfg.wifiCycleUs() / (1000.0 * cfg.coherenceTimeMs()));
    }

    private static final class Pairs {
        long count;
        double sx, sy, xx, yy, xy;

        void add(double x, double y) {
            count++;
            sx += x;
            sy += y;
            xx += x * x;
            yy += y * y;
            xy += x * y;
        }

        double mean() { return sy / count; }
        double std() { return Math.sqrt(yy / count - mean() * mean()); }
        double correlation() {
            return (xy - sx * sy / count) / Math.sqrt((xx - sx * sx / count) * (yy - sy * sy / count));
        }
    }
}
