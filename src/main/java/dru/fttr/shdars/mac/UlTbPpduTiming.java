package dru.fttr.shdars.mac;

import dru.fttr.shdars.config.SimulationConfig;

/** 控制实验共用的帧交换时序，单位为微秒。 */
public final class UlTbPpduTiming {
    public static final double TRIGGER_US = 52.0;
    public static final double SIFS_US = 16.0;
    public static final double BASE_PREAMBLE_US = 64.0;
    public static final double MULTI_STA_BA_US = 68.0;
    public static final double OFDM_SYMBOL_US = 13.6;
    // MCS 0 至 11 的每音调每符号净比特数，公分母为 6。整帧累加后只取整一次。
    private static final int[] SIXTHS_PER_TONE = {3, 6, 9, 12, 18, 24, 27, 30, 36, 40, 45, 50};

    private UlTbPpduTiming() {}

    public static int availableDataSymbols(SimulationConfig config) {
        double overhead = TRIGGER_US + 2 * SIFS_US + BASE_PREAMBLE_US + MULTI_STA_BA_US;
        return (int) Math.floor((config.wifiCycleUs() - overhead) / OFDM_SYMBOL_US);
    }

    public static double[] bitsPerDataTone() {
        return java.util.Arrays.stream(SIXTHS_PER_TONE).mapToDouble(n -> n / 6.0).toArray();
    }

    /** 仅计算数据音调承载的净载荷上限，不计导频，不另扣逐包封装。 */
    public static long payloadBits(int dataTones, int symbols, int streams, int mcs) {
        if (dataTones <= 0 || symbols < 0 || streams <= 0 || mcs < 0 || mcs >= SIXTHS_PER_TONE.length) {
            throw new IllegalArgumentException("Invalid OFDM allocation or MCS");
        }
        long count = Math.multiplyExact((long) dataTones * symbols, streams);
        return Math.multiplyExact(count, SIXTHS_PER_TONE[mcs]) / 6;
    }

    public static int packetCapacity(int dataTones, int symbols, int streams, int mcs, int packetBits) {
        if (packetBits <= 0) throw new IllegalArgumentException("Packet length must be positive");
        return Math.toIntExact(payloadBits(dataTones, symbols, streams, mcs) / packetBits);
    }

    public static double transmissionUs(SimulationConfig config) {
        return BASE_PREAMBLE_US + availableDataSymbols(config) * OFDM_SYMBOL_US;
    }

    public static double ppduDecodeReadyOffsetUs(SimulationConfig config) {
        return TRIGGER_US + SIFS_US + transmissionUs(config);
    }

    public static long firstEligiblePonFrameStartUs(double readyTimeUs, int ponFrameUs) {
        return (long) Math.ceil(readyTimeUs / ponFrameUs) * ponFrameUs;
    }
}
