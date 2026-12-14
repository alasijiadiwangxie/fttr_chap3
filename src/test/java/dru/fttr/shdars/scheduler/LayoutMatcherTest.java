package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.phy.RuTree80MHz.RuMode;
import dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout;

import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;
import static dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout.*;

public final class LayoutMatcherTest {
    private LayoutMatcherTest() {}

    public static void runAll() {
        for (int blocks : new int[]{1, 2}) {
            List<SubblockModeLayout> candidates = candidatesFor(blocks, true, true);
            int slots = blocks * 4;
            for (var winner : candidates) {
                double[][] r = new double[slots][slots], d = new double[slots][slots];
                for (int i = 0; i < slots; i++) {
                    double[][] better = winner.modeAt(i / 4) == RuMode.RRU ? r : d;
                    better[i][slots - i - 1] = 1;
                }
                var best = LayoutMatcher.choose(candidates, r, d, slots);
                check(best.layout() == winner && best.score() == slots, "unique winner " + winner);
                if (winner.isHybrid()) {
                    var pure = LayoutMatcher.choose(candidatesFor(2, true, false), r, d, slots);
                    check(pure.layout() == RRU_RRU && pure.score() == 4, "no mixing when disabled");
                }
            }
            double[][] zero = new double[slots][slots + 2];
            for (int n : new int[]{0, 1, slots - 1, slots, slots + 2}) {
                verify(candidates, zero, zero, n, candidates.get(0), 0);
            }
            for (double[] row : zero) Arrays.fill(row, 1);
            verify(candidates, zero, zero, slots + 2, candidates.get(0), slots);
            verify(candidates, zero, zero, 3, candidates.get(0), 3);

            var random = new SplittableRandom(42);
            for (int t = 0; t < 48; t++) {
                int n = 1 + t % (blocks == 1 ? 6 : 5);
                double[][] r = randomMatrix(random, slots, n), d = randomMatrix(random, slots, n);
                double best = -1;
                SubblockModeLayout winner = null;
                for (var layout : candidates) {
                    double score = exhaustive(layout, r, d, n, 0, 0);
                    if (score > best) {
                        best = score;
                        winner = layout;
                    }
                }
                verify(candidates, r, d, n, winner, best);
            }
        }
        // 只有一个终端能同时竞争两块的高分位置。第二个终端必须被分到其他槽位。
        double[][] r = new double[8][2], d = new double[8][2];
        r[0][0] = 9;
        r[0][1] = 8;
        d[4][0] = 10;
        verify(List.of(RRU_DRU, DRU_RRU), r, d, 2, RRU_DRU, 18);
        verify(List.of(DRU_RRU, RRU_DRU), r, r, 2, DRU_RRU, 9);
    }

    private static double[][] randomMatrix(SplittableRandom random, int slots, int n) {
        double[][] matrix = new double[slots][n + 1];
        for (double[] row : matrix) {
            for (int s = 0; s < n; s++) row[s] = Math.max(0, random.nextInt(-4, 8));
            row[n] = Double.NaN; // 缓存中未启用的列不应参与匹配。
        }
        return matrix;
    }

    /** 对小规模矩阵直接穷举跳过槽位或选择未匹配终端的全部路径。 */
    private static double exhaustive(SubblockModeLayout layout, double[][] r, double[][] d,
                                     int n, int slot, int used) {
        if (slot == r.length || Integer.bitCount(used) == n) return 0;
        double best = exhaustive(layout, r, d, n, slot + 1, used);
        double[] row = (layout.modeAt(slot / 4) == RuMode.RRU ? r : d)[slot];
        for (int s = 0; s < n; s++) {
            if ((used & (1 << s)) != 0) continue;
            best = Math.max(best, row[s] + exhaustive(layout, r, d, n, slot + 1, used | (1 << s)));
        }
        return best;
    }

    private static void verify(List<SubblockModeLayout> candidates, double[][] r, double[][] d,
                               int n, SubblockModeLayout winner, double expected) {
        var picked = LayoutMatcher.choose(candidates, r, d, n);
        check(picked.layout() == winner && picked.stationBySlot().length == r.length, "layout and width");
        boolean[] seen = new boolean[n];
        double score = 0;
        int allocated = 0;
        for (int i = 0; i < r.length; i++) {
            int s = picked.stationBySlot()[i];
            if (s == -1) continue;
            check(s >= 0 && s < n && !seen[s], "unique valid station");
            seen[s] = true;
            allocated++;
            score += (winner.modeAt(i / 4) == RuMode.RRU ? r : d)[i][s];
        }
        check(allocated == Math.min(n, r.length), "work conserving");
        near(expected, score, 0, "optimal score");
        near(score, picked.score(), 0, "assignment realizes score");
    }
}
