package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;

/** 仅从报告构造候选成功率。独立段干扰按四段的 16 种事件求期望，无当前掩码输入。 */
public final class RuForecast {
    private final SimulationConfig config;
    private final Sta[][] rooms;
    private final EesmSinrModel model;
    private final double[] probability = new double[16];
    private final double[][][] success;
    private final double[] ratios = new double[RuTree80MHz.TONE_GROUPS];
    private final double loss;

    public RuForecast(SimulationConfig config, Sta[][] rooms, EesmSinrModel model) {
        if (config.sinrMapping() != SimulationConfig.SinrMapping.RBIR)
            throw new IllegalArgumentException("SH-DARS requires the calibrated RBIR model");
        this.config = config;
        this.rooms = rooms;
        this.model = model;
        success = new double[2][config.totalStations()][4 * config.subblockCount()];
        loss = Math.pow(10, -config.obssDropDb()/10);
        // 固定干扰已包含在上一轮报告内，不能再扣一次。
        double p = config.obssMask() < 0 && loss < 1 ? config.obssInterferenceProb() : 0;
        for (int mask = 0; mask < 16; mask++) {
            int count = Integer.bitCount(mask);
            probability[mask] = Math.pow(p, count) * Math.pow(1-p, 4-count);
        }
    }

    public double success(RuMode mode, Sta sta, int slot) {
        return success[mode.ordinal()][sta.id()][slot];
    }

    public void update(int cycle, ChannelReport report) {
        if (config.sigmaFsDb() == 0 && cycle > (config.obssMask() < 0 ? 0 : 1)) return;
        for (var room : rooms) for (var sta : room) {
            double[] gain = report.reportedLinearGain()[sta.id()];
            for (int block = 0; block < config.subblockCount(); block++) {
                int start = block * RuTree80MHz.TONE_GROUPS;
                for (var mode : RuMode.values()) {
                    double[] target = success[mode.ordinal()][sta.id()];
                    java.util.Arrays.fill(target, 4*block, 4*block+4, 0);
                }
                for (int mask = 0; mask < 16; mask++) {
                    if (probability[mask] == 0) continue;
                    for (int g = 0; g < ratios.length; g++) {
                        boolean hit = (mask & (1 << (g / ObssInterference.GROUPS_PER_20MHZ))) != 0;
                        ratios[g] = model.scale(sta) * gain[start + g] * (hit ? loss : 1);
                    }
                    for (var mode : RuMode.values()) for (int k = 0; k < 4; k++) {
                        double[] target = success[mode.ordinal()][sta.id()];
                        var plan = Ru242TonePlan.of(mode, k);
                        double db = LinkPerformance.effectiveDb(config.sinrMapping(), model.mcs(sta), plan, ratios);
                        double ok = LinkPerformance.success(model.mcs(sta), db, sta.ac().bits);
                        target[4*block+k] = Math.min(1, target[4*block+k] + probability[mask] * ok);
                    }
                }
            }
        }
    }
}
