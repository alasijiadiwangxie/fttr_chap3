package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.phy.RuTree80MHz.RuMode;
import dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout;

import java.util.Arrays;
import java.util.List;

/** 固定 RU242，逐布局求所有子块联合的一对一分配。矩阵的前 stations 列对应非空 STA。 */
public final class LayoutMatcher {
    private LayoutMatcher() {}

    public record Choice(SubblockModeLayout layout, int[] stationBySlot, double score) {}

    public static Choice choose(List<SubblockModeLayout> candidates, double[][] regular,
                                double[][] distributed, int stations) {
        return choose(candidates, regular, distributed, stations, 0);
    }

    static Choice choose(List<SubblockModeLayout> candidates, double[][] regular, double[][] distributed,
                         int stations, int start) {
        if (candidates.isEmpty() || stations < 0) throw new IllegalArgumentException("no layout or invalid STA count");
        int slots = 4 * candidates.get(0).subblocks;
        double[][] weights = new double[slots][];
        Choice best = null;
        for (SubblockModeLayout layout : candidates) {
            if (4 * layout.subblocks != slots) throw new IllegalArgumentException("mixed channel widths");
            // 按共同的起点访问物理槽，避免空队列导致低频位置被优先占用。
            for (int i = 0; i < slots; i++) {
                int physical = (start + i) % slots;
                weights[i] = (layout.modeAt(physical / 4) == RuMode.RRU ? regular : distributed)[physical];
            }
            int[] match = assign(weights, stations);
            double score = 0;
            for (int i = 0; i < slots; i++) {
                if (match[i] >= 0) score += weights[i][match[i]];
            }
            // 同分保留候选列表中的首个布局。
            if (best == null || score > best.score() + slots * Math.ulp(best.score()))
                best = new Choice(layout, match, score);
        }
        if (start == 0) return best;
        int[] physical = new int[slots];
        for (int i = 0; i < slots; i++) physical[(start+i)%slots] = best.stationBySlot()[i];
        return new Choice(best.layout(), physical, best.score());
    }

    private static int[] assign(double[][] weights, int stations) {
        int slots = weights.length;
        boolean flat = stations <= slots;
        for (double[] row : weights) {
            if (row.length < stations) throw new IllegalArgumentException("missing STA weight");
            for (int s = 0; s < stations; s++) {
                if (row[s] < 0 || !Double.isFinite(row[s])) throw new IllegalArgumentException("invalid weight");
                if (row[s] != weights[0][s]) flat = false;
            }
        }
        // 全部槽位等价且容量充足时，顺序分配即为最优，避免反复求解同一匹配。
        if (flat) {
            int[] order = new int[slots];
            for (int i = 0; i < stations; i++) order[i] = i;
            Arrays.fill(order, stations, slots, -1);
            return order;
        }

        int[] match = HungarianMatcher.maxWeightMatch(weights, slots, stations);
        // 求解器省略零权边。仅补齐未匹配的两端，避免预测成功率为零时永远跳过该包。
        boolean[] used = new boolean[stations];
        for (int s : match) if (s >= 0) used[s] = true;
        int next = 0;
        for (int i = 0; i < slots; i++) {
            if (match[i] >= 0) continue;
            while (next < stations && used[next]) next++;
            if (next == stations) break;
            match[i] = next++;
        }
        return match;
    }
}
