package dru.fttr.shdars.traffic;

import java.util.SplittableRandom;

/**
 * 基于 SplitMix64 哈希混洗的确定性公共随机数（Deterministic CRN）引擎。
 * 确保同一随机种子下，所有对比方案面对逐比特一致的拓扑、流量到达、多径衰落、邻区干扰与译码抽样。
 */
public final class CrnStream {
    public static final long DOMAIN_TOPOLOGY = 1L;
    public static final long DOMAIN_TRAFFIC = 2L;
    public static final long DOMAIN_CHANNEL = 3L;
    public static final long DOMAIN_CSI_NOISE = 4L;
    public static final long DOMAIN_OBSS = 5L;
    public static final long DOMAIN_SLOT = 6L;

    private static final long DECODE_SALT = 0x94d049bb133111ebL;
    private static final long ATTEMPT_STEP = 0x9e3779b97f4a7c15L;

    private CrnStream() {}

    public static SplittableRandom stream(long seed, long domain, int entityId) {
        long coordinate = (domain << 32) | Integer.toUnsignedLong(entityId);
        return new SplittableRandom(mix64(mix64(seed) ^ coordinate));
    }

    public static double decodeUniform(long seed, long packetId, int attempt) {
        long base = mix64(mix64(seed ^ DECODE_SALT) ^ packetId);
        return (mix64(base + ATTEMPT_STEP * attempt) >>> 11) * 0x1.0p-53;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
