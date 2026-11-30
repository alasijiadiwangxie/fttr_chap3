package dru.fttr.shdars.config;

import java.util.Locale;

/**
 * 全系统不可变参数配置（Single Source of Truth），支持外部 .properties 加载与场景变体派生。
 */
public record SimulationConfig(
        int cycles,
        int warmupCycles,
        int wifiCycleUs,
        int ponFrameUs,
        double ponGuardUs,
        int sfuCount,
        int stasPerSfu,
        double edgeStaRatio,
        int subblockCount,
        int toneGroupsPerSubblock,
        int spatialStreams,
        double staMaxTxDbm,
        boolean enableLpiPsdLimit,
        double lpiPsdDbmPerMhz,
        double targetRssiDbm,
        double sigmaFsDb,
        double coherenceTimeMs,
        double freqCorrelation,
        int csiDelayCycles,
        double csiNoiseStdDb,
        double obssInterferenceProb,
        double obssInterferenceMinDb,
        double obssInterferenceMaxDb,
        double druImplementationLossDb,
        double druExtraPreambleUs,
        boolean enableDynamicMcs,
        int fixedMcsIndex,
        int maxRetries,
        double urgencyExponent,
        double riskPenaltyScale,
        double opticalBackpressureWeight,
        double modeSwitchHysteresis,
        boolean idealBsr,
        double ponUpstreamGbps,
        double kappaScale,
        double loadScale) {

    public SimulationConfig {
        if (warmupCycles < 0 || cycles <= warmupCycles) {
            throw new IllegalArgumentException("cycles must exceed non-negative warmupCycles");
        }
        if (wifiCycleUs <= 0 || ponFrameUs <= 0 || wifiCycleUs % ponFrameUs != 0) {
            throw new IllegalArgumentException("wifiCycleUs must be a positive multiple of ponFrameUs");
        }
        if (sfuCount < 1 || stasPerSfu < 1 || stasPerSfu > 63) {
            throw new IllegalArgumentException("sfuCount >= 1 and 1 <= stasPerSfu <= 63 required");
        }
        if (subblockCount != 1 && subblockCount != 2) {
            throw new IllegalArgumentException("subblockCount must be 1 (80 MHz) or 2 (160 MHz)");
        }
        if (toneGroupsPerSubblock != 144) {
            throw new IllegalArgumentException("Standard 802.11bn tree requires 144 tone-groups per 80 MHz subblock");
        }
        if (!Double.isFinite(edgeStaRatio) || edgeStaRatio < 0.0 || edgeStaRatio > 1.0) {
            throw new IllegalArgumentException("edgeStaRatio must be within [0, 1]");
        }
        if (!Double.isFinite(sigmaFsDb) || sigmaFsDb < 0.0) {
            throw new IllegalArgumentException("sigmaFsDb must be non-negative");
        }
        if (!Double.isFinite(obssInterferenceProb) || obssInterferenceProb < 0.0 || obssInterferenceProb > 1.0) {
            throw new IllegalArgumentException("obssInterferenceProb must be within [0, 1]");
        }
        if (!Double.isFinite(ponUpstreamGbps) || ponUpstreamGbps <= 0.0) {
            throw new IllegalArgumentException("ponUpstreamGbps must be positive");
        }
        if (!Double.isFinite(loadScale) || loadScale < 0.0) {
            throw new IllegalArgumentException("loadScale must be non-negative");
        }
        if (fixedMcsIndex < 0 || fixedMcsIndex > 11) {
            throw new IllegalArgumentException("fixedMcsIndex must be in 0..11");
        }
    }

    public static SimulationConfig defaults() {
        return new SimulationConfig(
                6_000,
                1_000,
                1_000,
                125,
                2.0,
                8,
                12,
                0.50,
                2,
                144,
                2,
                18.0,
                true,
                -1.0,
                -58.0,
                6.0,
                8.0,
                0.92,
                2,
                1.5,
                0.15,
                4.0,
                9.0,
                0.5,
                28.0,
                true,
                7,
                6,
                1.5,
                1.0,
                0.6,
                0.02,
                false,
                2.5,
                1.0,
                0.85);
    }

    public long measurementStartUs() {
        return (long) warmupCycles * wifiCycleUs;
    }

    public long measurementEndUs() {
        return (long) cycles * wifiCycleUs;
    }

    public int totalStations() {
        return Math.multiplyExact(sfuCount, stasPerSfu);
    }

    public int totalToneGroups() {
        return subblockCount * toneGroupsPerSubblock;
    }

    public SimulationConfig withHorizon(int newCycles, int newWarmup) {
        return new SimulationConfig(
                newCycles, newWarmup, wifiCycleUs, ponFrameUs, ponGuardUs,
                sfuCount, stasPerSfu, edgeStaRatio, subblockCount, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, enableLpiPsdLimit, lpiPsdDbmPerMhz, targetRssiDbm,
                sigmaFsDb, coherenceTimeMs, freqCorrelation, csiDelayCycles, csiNoiseStdDb,
                obssInterferenceProb, obssInterferenceMinDb, obssInterferenceMaxDb,
                druImplementationLossDb, druExtraPreambleUs, enableDynamicMcs, fixedMcsIndex,
                maxRetries, urgencyExponent, riskPenaltyScale, opticalBackpressureWeight,
                modeSwitchHysteresis, idealBsr, ponUpstreamGbps, kappaScale, loadScale);
    }

    public SimulationConfig withTopology(int newSfus, int newStasPerSfu, double newEdgeRatio) {
        return new SimulationConfig(
                cycles, warmupCycles, wifiCycleUs, ponFrameUs, ponGuardUs,
                newSfus, newStasPerSfu, newEdgeRatio, subblockCount, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, enableLpiPsdLimit, lpiPsdDbmPerMhz, targetRssiDbm,
                sigmaFsDb, coherenceTimeMs, freqCorrelation, csiDelayCycles, csiNoiseStdDb,
                obssInterferenceProb, obssInterferenceMinDb, obssInterferenceMaxDb,
                druImplementationLossDb, druExtraPreambleUs, enableDynamicMcs, fixedMcsIndex,
                maxRetries, urgencyExponent, riskPenaltyScale, opticalBackpressureWeight,
                modeSwitchHysteresis, idealBsr, ponUpstreamGbps, kappaScale, loadScale);
    }

    public SimulationConfig withSigmaFsDb(double newSigmaFsDb) {
        return new SimulationConfig(
                cycles, warmupCycles, wifiCycleUs, ponFrameUs, ponGuardUs,
                sfuCount, stasPerSfu, edgeStaRatio, subblockCount, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, enableLpiPsdLimit, lpiPsdDbmPerMhz, targetRssiDbm,
                newSigmaFsDb, coherenceTimeMs, freqCorrelation, csiDelayCycles, csiNoiseStdDb,
                obssInterferenceProb, obssInterferenceMinDb, obssInterferenceMaxDb,
                druImplementationLossDb, druExtraPreambleUs, enableDynamicMcs, fixedMcsIndex,
                maxRetries, urgencyExponent, riskPenaltyScale, opticalBackpressureWeight,
                modeSwitchHysteresis, idealBsr, ponUpstreamGbps, kappaScale, loadScale);
    }

    public SimulationConfig withChannelDynamics(int newCsiDelay, double newCoherenceMs, double newObssProb) {
        return new SimulationConfig(
                cycles, warmupCycles, wifiCycleUs, ponFrameUs, ponGuardUs,
                sfuCount, stasPerSfu, edgeStaRatio, subblockCount, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, enableLpiPsdLimit, lpiPsdDbmPerMhz, targetRssiDbm,
                sigmaFsDb, newCoherenceMs, freqCorrelation, newCsiDelay, csiNoiseStdDb,
                newObssProb, obssInterferenceMinDb, obssInterferenceMaxDb,
                druImplementationLossDb, druExtraPreambleUs, enableDynamicMcs, fixedMcsIndex,
                maxRetries, urgencyExponent, riskPenaltyScale, opticalBackpressureWeight,
                modeSwitchHysteresis, idealBsr, ponUpstreamGbps, kappaScale, loadScale);
    }

    public SimulationConfig withPonAndLoad(double newPonGbps, double newLoadScale) {
        return new SimulationConfig(
                cycles, warmupCycles, wifiCycleUs, ponFrameUs, ponGuardUs,
                sfuCount, stasPerSfu, edgeStaRatio, subblockCount, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, enableLpiPsdLimit, lpiPsdDbmPerMhz, targetRssiDbm,
                sigmaFsDb, coherenceTimeMs, freqCorrelation, csiDelayCycles, csiNoiseStdDb,
                obssInterferenceProb, obssInterferenceMinDb, obssInterferenceMaxDb,
                druImplementationLossDb, druExtraPreambleUs, enableDynamicMcs, fixedMcsIndex,
                maxRetries, urgencyExponent, riskPenaltyScale, opticalBackpressureWeight,
                modeSwitchHysteresis, idealBsr, newPonGbps, kappaScale, newLoadScale);
    }

    public SimulationConfig withAblation(int newSubblocks, boolean dynamicMcs, int fixedMcs, boolean lpiPsd) {
        return new SimulationConfig(
                cycles, warmupCycles, wifiCycleUs, ponFrameUs, ponGuardUs,
                sfuCount, stasPerSfu, edgeStaRatio, newSubblocks, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, lpiPsd, lpiPsdDbmPerMhz, targetRssiDbm,
                sigmaFsDb, coherenceTimeMs, freqCorrelation, csiDelayCycles, csiNoiseStdDb,
                obssInterferenceProb, obssInterferenceMinDb, obssInterferenceMaxDb,
                druImplementationLossDb, druExtraPreambleUs, dynamicMcs, fixedMcs,
                maxRetries, urgencyExponent, riskPenaltyScale, opticalBackpressureWeight,
                modeSwitchHysteresis, idealBsr, ponUpstreamGbps, kappaScale, loadScale);
    }

    public String toJsonObject() {
        return String.format(Locale.ROOT,
                "{\"cycles\":%d,\"warmup_cycles\":%d,\"wifi_cycle_us\":%d,\"pon_frame_us\":%d,"
                        + "\"pon_guard_us\":%s,\"sfu_count\":%d,\"stas_per_sfu\":%d,\"edge_sta_ratio\":%s,"
                        + "\"subblock_count\":%d,\"tone_groups_per_subblock\":%d,\"spatial_streams\":%d,"
                        + "\"sta_max_tx_dbm\":%s,\"enable_lpi_psd_limit\":%b,\"lpi_psd_dbm_per_mhz\":%s,"
                        + "\"target_rssi_dbm\":%s,\"sigma_fs_db\":%s,\"coherence_time_ms\":%s,"
                        + "\"freq_correlation\":%s,\"csi_delay_cycles\":%d,\"csi_noise_std_db\":%s,"
                        + "\"obss_interference_prob\":%s,\"dru_implementation_loss_db\":%s,"
                        + "\"dru_extra_preamble_us\":%s,\"enable_dynamic_mcs\":%b,\"fixed_mcs_index\":%d,"
                        + "\"max_retries\":%d,\"urgency_exponent\":%s,\"risk_penalty_scale\":%s,"
                        + "\"optical_backpressure_weight\":%s,\"mode_switch_hysteresis\":%s,"
                        + "\"ideal_bsr\":%b,\"pon_upstream_gbps\":%s,\"kappa_scale\":%s,\"load_scale\":%s}",
                cycles, warmupCycles, wifiCycleUs, ponFrameUs, ponGuardUs,
                sfuCount, stasPerSfu, edgeStaRatio, subblockCount, toneGroupsPerSubblock, spatialStreams,
                staMaxTxDbm, enableLpiPsdLimit, lpiPsdDbmPerMhz, targetRssiDbm,
                sigmaFsDb, coherenceTimeMs, freqCorrelation, csiDelayCycles, csiNoiseStdDb,
                obssInterferenceProb, druImplementationLossDb, druExtraPreambleUs,
                enableDynamicMcs, fixedMcsIndex, maxRetries, urgencyExponent, riskPenaltyScale,
                opticalBackpressureWeight, modeSwitchHysteresis, idealBsr,
                ponUpstreamGbps, kappaScale, loadScale);
    }
}
