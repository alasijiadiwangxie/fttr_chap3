package dru.fttr.shdars.mac;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.phy.RuTree80MHz;

/**
 * IEEE 802.11bn UHR UL TB PPDU 微秒级帧交换时序账本：
 * Basic Trigger (52 us) + SIFS (16 us) + UHR Preamble (64 us + DRU extra) + Data Symbols + SIFS (16 us) + M-BA (68 us).
 */
public final class UlTbPpduTiming {
    public static final double TRIGGER_US = 52.0;
    public static final double SIFS_US = 16.0;
    public static final double BASE_PREAMBLE_US = 64.0;
    public static final double MULTI_STA_BA_US = 68.0;
    public static final double OFDM_SYMBOL_US = 13.6;

    private UlTbPpduTiming() {}

    public static double preambleDurationUs(SimulationConfig config, RuTree80MHz.SubblockModeLayout layout) {
        return BASE_PREAMBLE_US + (layout.usesDru() ? config.druExtraPreambleUs() : 0.0);
    }

    public static int availableDataSymbols(SimulationConfig config, RuTree80MHz.SubblockModeLayout layout) {
        double overheadUs = TRIGGER_US + SIFS_US + preambleDurationUs(config, layout) + SIFS_US + MULTI_STA_BA_US;
        double availableDataUs = Math.max(0.0, config.wifiCycleUs() - overheadUs);
        return (int) Math.floor(availableDataUs / OFDM_SYMBOL_US);
    }

    public static double ppduDecodeReadyOffsetUs(SimulationConfig config, RuTree80MHz.SubblockModeLayout layout) {
        int symbols = availableDataSymbols(config, layout);
        return TRIGGER_US + SIFS_US + preambleDurationUs(config, layout) + symbols * OFDM_SYMBOL_US;
    }

    public static long firstEligiblePonFrameStartUs(double readyTimeUs, int ponFrameUs) {
        return (long) Math.ceil(readyTimeUs / ponFrameUs) * ponFrameUs;
    }
}
