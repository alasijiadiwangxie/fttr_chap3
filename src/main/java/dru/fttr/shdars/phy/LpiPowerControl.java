package dru.fttr.shdars.phy;

import dru.fttr.shdars.config.SimulationConfig;

/** RU242 共用目标接收功率与终端总功率上限，不引入分布带宽带来的功率增益。 */
public final class LpiPowerControl {
    private LpiPowerControl() {}

    public static double transmitPowerDbm(SimulationConfig config, double pathLossDb) {
        return Math.min(config.staMaxTxDbm(), config.targetRssiDbm() + pathLossDb);
    }

    public static double toneNoiseRatioScale(SimulationConfig config, double pathLossDb) {
        double noiseDbm = -174.0 + 6.0 + 10.0 * Math.log10(RuTree80MHz.RuSize.RU242.tones * 78_125.0);
        double receivedDbm = transmitPowerDbm(config, pathLossDb) - pathLossDb;
        return Math.pow(10.0, (receivedDbm - noiseDbm) / 10.0) / config.spatialStreams();
    }
}
