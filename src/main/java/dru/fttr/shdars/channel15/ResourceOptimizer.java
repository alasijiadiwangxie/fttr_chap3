package dru.fttr.shdars.channel15;

import java.util.Arrays;
import java.util.IdentityHashMap;

/**
 * 每个房间独立求解。两棵树共 32 个逻辑叶，节点编号只在各自布局下解释。
 * 按业务等级顺序处理 STA，动态规划状态为 (已处理终端数，已占用叶集合)。
 * 同一状态只需保留字典序最优的前缀。调用者应复用只读的容量表与预测表。
 */
public final class ResourceOptimizer {
    private static final int[] TONES = {52, 106, 242, 484};
    private static final int[] OFFSET = {0, 16, 24, 28};
    private static final int[] LEAVES = new int[60];
    private static final int[] SIZE = new int[60];
    private static final long[] CHILDREN = new long[60];
    private static final int[][] COLUMN = new int[4][60];

    static {
        for (int b = 0; b < 2; b++) for (int k = 0; k < 4; k++) {
            for (int slot = 0; slot < (16 >> k); slot++) {
                int n = 30 * b + OFFSET[k] + slot;
                SIZE[n] = k;
                LEAVES[n] = ((1 << (1 << k)) - 1) << (16 * b + (slot << k));
                for (int m = 30 * b; m < n; m++)
                    if ((LEAVES[m] & LEAVES[n]) == LEAVES[m]) CHILDREN[n] |= 1L << m;
                for (int l = 0; l < 4; l++) {
                    boolean distributed = l == 1 || l == 3 - b;
                    COLUMN[l][n] = n + 30 * (b + (distributed ? 1 : 0));
                }
            }
        }
    }

    public int layout;
    public final int[] selected = new int[8];
    public int ties;

    // 两个 long 分别存 (VO,VI)、(BE,BK)，每类只有两台，单台最多 80 × 700000。
    private static final class Choices {
        final long[] nodes, high, low;
        final int[] cost;

        Choices(int ac, int q, int[] cap, int[] p, int[] columns) {
            long[] keys = new long[60];
            int count = 0;
            for (int n = 0; n < 60; n++) {
                int k = SIZE[n];
                long value = (long) Math.min(q, cap[k]) * p[columns[n]];
                if (value > 0) keys[count++] = (-value << 8) | (k << 6) | n;
            }
            Arrays.sort(keys, 0, count);
            // 某后代节点已能获得同等或更高收益，保留该父节点不会改进最优解。
            long accepted = 0;
            int groups = 0, kept = 0;
            for (int i = 0; i < count; i++) {
                int n = (int) keys[i] & 63;
                if ((accepted & CHILDREN[n]) != 0) continue;
                if (kept == 0 || (keys[i] >> 6) != (keys[kept - 1] >> 6)) groups++;
                accepted |= 1L << n;
                keys[kept++] = keys[i];
            }
            // 最后一项对应不分配，预期成功包数和占用均为零。
            nodes = new long[groups + 1];
            high = new long[groups + 1];
            low = new long[groups + 1];
            cost = new int[groups + 1];
            for (int i = 0, j = -1; i < kept; i++) {
                if (i == 0 || (keys[i] >> 6) != (keys[i - 1] >> 6)) {
                    j++;
                    long value = -(keys[i] >> 8) << ((ac & 1) == 0 ? 32 : 0);
                    if (ac < 2) high[j] = value;
                    else low[j] = value;
                    cost[j] = TONES[(int) (keys[i] >> 6) & 3];
                }
                nodes[j] |= 1L << (keys[i] & 63);
            }
        }

        int first(long free) {
            int i = 0;
            while (nodes[i] != 0 && (free & nodes[i]) == 0) i++;
            return i;
        }
    }

    private static final class Plan {
        final Choices[][] options = new Choices[4][];
        final int[] columns;
        final int[][] prob;

        Plan(int layout, int[][] capacity, int[][] probabilities) {
            columns = COLUMN[layout];
            prob = probabilities;
            for (int a = 0; a < 4; a++)
                options[a] = new Choices[Arrays.stream(capacity[a]).max().orElseThrow() + 1];
        }

        Choices choices(int a, int q, int[] capacity) {
            int n = Math.min(q, options[a].length - 1);
            if (options[a][n] == null) options[a][n] = new Choices(a, n, capacity, prob[a], columns);
            return options[a][n];
        }
    }

    private static final long ALL = (1L << 60) - 1;
    private static final long[] FREE_AFTER = new long[60];
    static {
        for (int i = 0; i < 60; i++) for (int j = 0; j < 60; j++)
            if ((LEAVES[i] & LEAVES[j]) == 0) FREE_AFTER[i] |= 1L << j;
    }

    private final IdentityHashMap<int[][], Plan[]> cache = new IdentityHashMap<>();
    private int[][] capacities;
    private final Choices[] queue = new Choices[8];
    private final int[] shift = new int[8];
    private final long[] solutions = new long[4];
    private int active;
    private long bestHigh, bestLow, bestAllocation;
    private int bestCost;

    // 定长直接映射缓存。散列碰撞只产生重算，只有键完全一致才比较前缀。
    private static final int BITS = 12;
    private final long[] key = new long[1 << BITS];
    private final long[] priorHigh = new long[1 << BITS], priorLow = new long[1 << BITS];
    private final int[] priorCost = new int[1 << BITS];
    private long generation;

    public void solve(int[] backlog, int[][] capacity, int[][] probabilities, int allowed, int rotation) {
        if (capacity != capacities) {
            capacities = capacity;
            cache.clear();
        }
        Plan[] plans = cache.computeIfAbsent(probabilities, p -> new Plan[4]);
        int winners = 0;
        long high = -1, low = -1;
        int cost = Integer.MAX_VALUE;
        for (int l = 0; l < 4; l++) {
            if ((allowed & (1 << l)) == 0) continue;
            if (plans[l] == null) plans[l] = new Plan(l, capacity, probabilities);
            Plan plan = plans[l];
            active = 0;
            for (int j = 0; j < 8; j++) {
                int a = j >> 1;
                int sta = a + 4 * ((rotation + j) & 1);
                if (backlog[sta] <= 0) continue;
                Choices c = plan.choices(a, backlog[sta], capacity[a]);
                if (c.nodes[0] == 0) continue;
                queue[active] = c;
                shift[active++] = 6 * sta;
            }
            bestHigh = -1;
            bestLow = -1;
            bestCost = Integer.MAX_VALUE;
            generation += 1L << 36;
            search(0, 0, ALL, 0, 0, 0, 0);
            int cmp = compare(bestHigh, bestLow, bestCost, high, low, cost);
            if (cmp < 0) continue;
            if (cmp > 0) {
                winners = 0;
                high = bestHigh;
                low = bestLow;
                cost = bestCost;
            }
            winners |= 1 << l;
            solutions[l] = bestAllocation;
        }
        ties = Integer.bitCount(winners);
        if (ties == 0) throw new IllegalArgumentException("empty layout set");
        for (int n = Math.floorMod(rotation, ties); n > 0; n--) winners &= winners - 1;
        layout = Integer.numberOfTrailingZeros(winners);
        long packed = solutions[layout];
        for (int sta = 0; sta < 8; sta++, packed >>>= 6) {
            int node = ((int) packed & 63) - 1;
            selected[sta] = node < 0 ? -1 : COLUMN[layout][node];
        }
    }

    private static int compare(long h, long l, int c, long h2, long l2, int c2) {
        if (h != h2) return Long.compare(h, h2);
        if (l != l2) return Long.compare(l, l2);
        return Integer.compare(c2, c);
    }

    private void search(int d, int occupied, long free, long h, long l, int cost, long allocation) {
        if (d == active || free == 0) {
            if (compare(h, l, cost, bestHigh, bestLow, bestCost) > 0) {
                bestHigh = h;
                bestLow = l;
                bestCost = cost;
                bestAllocation = allocation;
            }
            return;
        }
        if (bestHigh >= 0) {
            long id = generation | ((long) d << 32) | Integer.toUnsignedLong(occupied);
            int bucket = (occupied * 0x9e3779b9 + d) >>> (32 - BITS);
            if (key[bucket] == id && compare(h, l, cost, priorHigh[bucket],
                    priorLow[bucket], priorCost[bucket]) <= 0) return;
            key[bucket] = id;
            priorHigh[bucket] = h;
            priorLow[bucket] = l;
            priorCost[bucket] = cost;
        }
        // 剩余 STA 各自独立选最优节点，暂不考虑相互冲突，得到可证明的上界。
        long upperH = h, upperL = l;
        int minCost = cost;
        for (int s = d + 1; s < active; s++) {
            Choices c = queue[s];
            int j = c.first(free);
            upperH += c.high[j];
            upperL += c.low[j];
            minCost += c.cost[j];
        }
        Choices c = queue[d];
        for (int j = c.first(free); ; j++) {
            long possible = c.nodes[j] & free;
            if (possible == 0 && c.nodes[j] != 0) continue;
            long maxH = upperH + c.high[j], maxL = upperL + c.low[j];
            int least = minCost + c.cost[j];
            if (compare(maxH, maxL, least, bestHigh, bestLow, bestCost) <= 0) return;
            if (possible == 0) {
                search(d + 1, occupied, free, h, l, cost, allocation);
                return;
            }
            do {
                int n = Long.numberOfTrailingZeros(possible);
                search(d + 1, occupied | LEAVES[n], free & FREE_AFTER[n], h + c.high[j],
                        l + c.low[j], cost + c.cost[j], allocation | ((n + 1L) << shift[d]));
                if (compare(maxH, maxL, least, bestHigh, bestLow, bestCost) <= 0) return;
                possible &= possible - 1;
            } while (possible != 0);
        }
    }
}
