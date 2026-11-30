package dru.fttr.shdars.phy;

import dru.fttr.shdars.config.SimulationConfig;

/**
 * 6 GHz LPI（Low Power Indoor）法规功率谱密度（PSD）上限与上行目标接收功率（UL Target RSSI）联合功率推导模型。
 */
public final class LpiPowerControl {
    private LpiPowerControl() {}

    public static double regulatoryMaxPowerDbm(
            SimulationConfig config,
            RuTree80MHz.RuSize size,
            RuTree80MHz.RuMode mode) {
        if (!config.enableLpiPsdLimit()) {
            return config.staMaxTxDbm();
        }
        double psdWidthMhz = (mode == RuTree80MHz.RuMode.RRU)
                ? size.rruPsdWidthMhz
                : size.druPsdWidthMhz;
        if (psdWidthMhz <= 0.0) {
            return Double.NEGATIVE_INFINITY;
        }
        double psdCapDbm = config.lpiPsdDbmPerMhz() + 10.0 * Math.log10(psdWidthMhz);
        return Math.min(config.staMaxTxDbm(), psdCapDbm);
    }

    public static double transmitPowerDbm(
            SimulationConfig config,
            double pathLossDb,
            RuTree80MHz.RuSize size,
            RuTree80MHz.RuMode mode) {
        double regCapDbm = regulatoryMaxPowerDbm(config, size, mode);
        // IEEE 802.11ax/be/bn Trigger UL power control scales Target RSSI relative to 20 MHz (242-tone) reference
        double ruBandwidthScaleDb = 10.0 * Math.log10(size.tones / 242.0);
        double openLoopTargetDbm = config.targetRssiDbm() + ruBandwidthScaleDb + pathLossDb;
        return Math.min(regCapDbm, openLoopTargetDbm);
    }

    public static double toneNoiseRatioScale(
            SimulationConfig config,
            double pathLossDb,
            RuTree80MHz.RuSize size,
            RuTree80MHz.RuMode mode) {
        double txDbm = transmitPowerDbm(config, pathLossDb, size, mode);
        if (!Double.isFinite(txDbm)) {
            return 0.0;
        }
        double thermalNoiseDbm = -174.0 + 6.0 + 10.0 * Math.log10(size.tones * 78_125.0);
        double implLossDb = (mode == RuTree80MHz.RuMode.DRU) ? config.druImplementationLossDb() : 0.0;
        return Math.pow(10.0, (txDbm - pathLossDb - thermalNoiseDbm - implLossDb) / 10.0)
                / config.spatialStreams();
    }
}
