package dru.fttr.shdars.phy;

import dru.fttr.shdars.phy.RuTree80MHz.RuMode;
import dru.fttr.shdars.phy.RuTree80MHz.RuNode;

import java.util.Arrays;
import java.util.List;

/** 一个 80 MHz 子块的带符号 FFT 索引。RRU 采用 802.11-2024 表 27-10、27-43，
 * DRU 采用 2024-11-18 DRU 草案表 38-x3 及 DBW80 导频表，不含功率增益。 */
public final class Ru242TonePlan {
    public static final int FFT_SIZE = 1024;
    private static final int[] RRU_START = {-500, -258, 17, 259};
    private static final int[] DRU_SHIFT = {0, 2, 1, 3};
    private static final int[][] RRU_PILOTS = {
        {-494, -468, -426, -400, -360, -334, -292, -266},
        {-252, -226, -184, -158, -118, -92, -50, -24},
        {24, 50, 92, 118, 158, 184, 226, 252},
        {266, 292, 334, 360, 400, 426, 468, 494}
    };
    private static final int[][] DRU_PILOTS = {
        {-403, -315, -227, -139, 97, 185, 273, 361},
        {-381, -293, -205, -117, 119, 207, 295, 383},
        {-326, -238, -150, -62, 174, 262, 350, 438},
        {-348, -260, -172, -84, 152, 240, 328, 416}
    };
    private static final Ru242TonePlan[][] PLANS = new Ru242TonePlan[2][4];
    static {
        for (RuMode mode : RuMode.values()) {
            List<RuNode> slots = RuTree80MHz.of(mode).slots242;
            for (int i = 0; i < 4; i++) PLANS[mode.ordinal()][i] = new Ru242TonePlan(slots.get(i), i);
        }
    }

    public final RuNode node;
    private final int[] data = new int[234];
    private final int[] pilots;
    // 同一频率组共享信道值。保留实际数据音调数作为权重，避免按组均分或把导频算进载荷。
    private final int[] groups;
    private final int[] counts;
    private final int[] segments = new int[4];

    private Ru242TonePlan(RuNode node, int slot) {
        this.node = node;
        boolean regular = node.mode() == RuMode.RRU;
        pilots = (regular ? RRU_PILOTS : DRU_PILOTS)[slot];
        int[] weights = new int[RuTree80MHz.TONE_GROUPS];
        int n = 0;
        for (int i = 0; i < 242; i++) {
            int k = regular ? RRU_START[slot] + i
                    : DRU_SHIFT[slot] + (i < 121 ? -499 + 4 * i : 17 + 4 * (i - 121));
            if (Arrays.binarySearch(pilots, k) >= 0) continue;
            data[n++] = k;
            int bin = k + FFT_SIZE / 2;
            weights[bin * weights.length / FFT_SIZE]++;
            segments[bin / 256]++;
        }
        if (n != data.length) throw new IllegalStateException("Malformed RU242 pilot set");
        groups = java.util.stream.IntStream.range(0, weights.length).filter(g -> weights[g] > 0).toArray();
        counts = Arrays.stream(groups).map(g -> weights[g]).toArray();
    }

    public static Ru242TonePlan of(RuMode mode, int slot) { return PLANS[mode.ordinal()][slot]; }

    public static Ru242TonePlan of(RuNode node) {
        if (node.size() != RuTree80MHz.RuSize.RU242) throw new IllegalArgumentException("expected RU242");
        for (var plan : PLANS[node.mode().ordinal()]) if (plan.node == node) return plan;
        throw new IllegalArgumentException("unknown RU242");
    }

    public int dataTone(int i) { return data[i]; }
    public int pilotTone(int i) { return pilots[i]; }
    public int groupCount() { return groups.length; }
    public int group(int i) { return groups[i]; }
    public int weight(int i) { return counts[i]; }
    public int segmentWeight(int segment) { return segments[segment]; }
}
