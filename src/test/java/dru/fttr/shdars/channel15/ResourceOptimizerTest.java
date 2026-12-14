package dru.fttr.shdars.channel15;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.SplittableRandom;

import static dru.fttr.shdars.TestSupport.check;

public final class ResourceOptimizerTest {
    // 两个 80 MHz 子块的列起点，依次为 RR、DD、RD、DR。
    private static final int[][] BASE = {{0, 60}, {30, 90}, {0, 90}, {30, 60}};
    private static final int[] OFFSET = {0, 16, 24, 28};
    private static final int[] TONES = {52, 106, 242, 484};
    private static final Score ZERO = new Score(0, 0, 0, 0, 0);

    private ResourceOptimizerTest() {}

    public static void runAll() {
        ResourceOptimizer solver = new ResourceOptimizer();
        int[][] capacity = {{1, 2, 4, 8}, {1, 2, 4, 8}, {1, 2, 4, 8}, {1, 2, 4, 8}};
        int[] pair = {2, 0, 0, 0, 2, 0, 0, 0};
        int[][] single = new int[4][120];
        single[0][0] = 700_000;
        for (int r = 0; r < 4; r++) {
            verify(solver, pair, capacity, single, 15, r, "one slot");
            check(solver.selected[4 * (r % 2)] == 0, "equal stations must alternate");
            verify(solver, new int[8], capacity, single, 15, r, "empty queues");
        }
        verify(solver, pair, capacity, new int[4][120], 15, 0, "zero probability");

        int[][] conflict = new int[4][120];
        conflict[0][16] = 500_000;
        conflict[0][0] = conflict[0][1] = 600_000;
        verify(solver, pair, capacity, conflict, 1, 0, "siblings beat parent");
        check(solver.selected[0] < 2 && solver.selected[4] < 2, "both children served");
        // 预测表复用，但容量表已换，最优分配从两个子节点变为父节点。
        int[][] changed = {{0, 2, 4, 8}, capacity[1], capacity[2], capacity[3]};
        verify(solver, pair, changed, conflict, 1, 0, "new capacity");
        check(solver.selected[0] == 16 && solver.selected[4] == -1, "parent only");

        int[][] priority = new int[4][120];
        priority[0][119] = 1;
        priority[1][104] = priority[1][105] = 700_000;
        verify(solver, new int[]{1, 1, 0, 0, 0, 1, 0, 0}, capacity, priority, 2, 0, "priority");
        check(solver.selected[0] == 119, "VO gain beats larger VI gain on overlapping RUs");

        int[][] blind = new int[4][120];
        for (int[] row : blind) Arrays.fill(row, 700_000);
        for (int r = 0; r < 4; r++) {
            verify(solver, pair, capacity, blind, 15, r, "four tied layouts");
            check(solver.layout == r && solver.ties == 4, "layout rotation");
        }
        int[][] favored = new int[4][120];
        for (int layout = 0; layout < 4; layout++) {
            favored[layout][BASE[layout][0]] = favored[layout][BASE[layout][1]] = 700_000;
        }
        for (int layout = 0; layout < 4; layout++) {
            int[] q = new int[8];
            q[layout] = q[layout + 4] = 1;
            verify(solver, q, capacity, favored, 15, 0, "unique layout " + layout);
            check(solver.layout == layout && solver.ties == 1, "unique winner");
        }

        var random = new SplittableRandom(15080);
        for (int t = 0; t < 32; t++) {
            int[] q = new int[8];
            int[][] cap = new int[4][4], p = new int[4][120];
            for (int i = 0; i < q.length; i++) q[i] = t % 4 == 0 ? 100 : random.nextInt(10);
            for (int a = 0; a < 4; a++) {
                for (int k = 0; k < 4; k++) cap[a][k] = random.nextInt((10 << k) + 1);
                Arrays.sort(cap[a]);
                for (int j = 0; j < 120; j++) {
                    p[a][j] = t % 2 == 0 ? random.nextInt(8) * 100_000 : random.nextInt(700_001);
                }
            }
            verify(solver, q, cap, p, 15, t, "random " + t);
            verify(solver, q, cap, p, 1 << (t % 4), t + 1, "fixed layout " + t);
        }
    }

    private record Score(int vo, int vi, int be, int bk, int tones) implements Comparable<Score> {
        Score add(int ac, int gain, int size) {
            return new Score(vo + (ac == 0 ? gain : 0), vi + (ac == 1 ? gain : 0),
                    be + (ac == 2 ? gain : 0), bk + (ac == 3 ? gain : 0), tones + TONES[size]);
        }

        public int compareTo(Score other) {
            if (vo != other.vo) return Integer.compare(vo, other.vo);
            if (vi != other.vi) return Integer.compare(vi, other.vi);
            if (be != other.be) return Integer.compare(be, other.be);
            if (bk != other.bk) return Integer.compare(bk, other.bk);
            return Integer.compare(other.tones, tones);
        }
    }

    // 独立对照算法按叶序推进，状态只记录已服务终端。跳过一叶或分配从这里开始的整棵子树。
    private static Score optimum(int[] q, int[][] cap, int[][] p, int layout) {
        Score[][] dp = new Score[33][256];
        dp[0][0] = ZERO;
        for (int leaf = 0; leaf < 32; leaf++) {
            for (int mask = 0; mask < 256; mask++) {
                Score prefix = dp[leaf][mask];
                if (prefix == null) continue;
                improve(dp[leaf + 1], mask, prefix);
                for (int k = 0; k < 4 && leaf % (1 << k) == 0; k++) {
                    int col = BASE[layout][leaf / 16] + OFFSET[k] + (leaf % 16 >> k);
                    for (int i = 0; i < 8; i++) {
                        if ((mask & (1 << i)) != 0) continue;
                        int a = i % 4;
                        int gain = Math.min(q[i], cap[a][k]) * p[a][col];
                        if (gain > 0) improve(dp[leaf + (1 << k)], mask | (1 << i), prefix.add(a, gain, k));
                    }
                }
            }
        }
        Score best = ZERO;
        for (Score s : dp[32]) if (s != null && s.compareTo(best) > 0) best = s;
        return best;
    }

    private static void improve(Score[] row, int mask, Score s) {
        if (row[mask] == null || s.compareTo(row[mask]) > 0) row[mask] = s;
    }

    private static void verify(ResourceOptimizer solver, int[] q, int[][] cap, int[][] p,
                               int allowed, int rotation, String test) {
        var winners = new ArrayList<Integer>();
        Score best = ZERO;
        for (int layout = 0; layout < 4; layout++) {
            if ((allowed & (1 << layout)) == 0) continue;
            Score score = optimum(q, cap, p, layout);
            if (score.compareTo(best) > 0) {
                winners.clear();
                best = score;
            }
            if (score.equals(best)) winners.add(layout);
        }
        solver.solve(q, cap, p, allowed, rotation);
        check(solver.ties == winners.size(), test + " tied layouts " + winners);
        check(solver.layout == winners.get(rotation % winners.size()), test + " layout rotation");
        Score actual = ZERO;
        boolean[] used = new boolean[32];
        for (int i = 0; i < 8; i++) {
            int col = solver.selected[i];
            if (col == -1) continue;
            check(col >= 0 && col < 120, test + " column out of bounds");
            int block = col / 60, node = col % 30;
            check(col - node == BASE[solver.layout][block], test + " wrong block mode");
            int k = node < 16 ? 0 : node < 24 ? 1 : node < 28 ? 2 : 3;
            int first = 16 * block + (node - OFFSET[k]) * (1 << k);
            for (int leaf = first; leaf < first + (1 << k); leaf++) {
                check(!used[leaf], test + " occupied leaf " + leaf);
                used[leaf] = true;
            }
            int a = i % 4;
            int gain = Math.min(q[i], cap[a][k]) * p[a][col];
            check(gain > 0, test + " unproductive allocation");
            actual = actual.add(a, gain, k);
        }
        check(actual.equals(best), test + " expected " + best + " got " + actual);
    }
}
