package dru.fttr.shdars.scheduler;

import java.util.Arrays;

/**
 * 精确二分图最大权匹配求解器（Kuhn-Munkres / Hungarian 算法）。
 * 自动将较小维度作为外层行循环，复杂度严格为 O(min(R,C)^2 * max(R,C))，单次调用仅微秒级。
 */
public final class HungarianMatcher {
    private HungarianMatcher() {}

    /**
     * 求 rows (RU 槽位) 到 cols (STA) 的最大非负权匹配。
     * 返回长度为 rowCount 的数组 matchRowToCol，未匹配项为 -1。
     */
    public static int[] maxWeightMatch(double[][] weights, int rowCount, int colCount) {
        int[] result = new int[rowCount];
        Arrays.fill(result, -1);
        if (rowCount == 0 || colCount == 0) {
            return result;
        }
        if (rowCount > colCount) {
            double[][] transposed = new double[colCount][rowCount];
            for (int r = 0; r < rowCount; r++) {
                for (int c = 0; c < colCount; c++) {
                    transposed[c][r] = weights[r][c];
                }
            }
            int[] colToRow = solveRowsLeqCols(transposed, colCount, rowCount);
            for (int c = 0; c < colCount; c++) {
                int r = colToRow[c];
                if (r >= 0) {
                    result[r] = c;
                }
            }
            return result;
        }
        return solveRowsLeqCols(weights, rowCount, colCount);
    }

    private static int[] solveRowsLeqCols(double[][] weights, int n, int m) {
        int[] rowToCol = new int[n];
        Arrays.fill(rowToCol, -1);

        double maxEntry = 0.0;
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < m; c++) {
                if (weights[r][c] > maxEntry) {
                    maxEntry = weights[r][c];
                }
            }
        }
        if (maxEntry <= 0.0) {
            return rowToCol;
        }

        double[] u = new double[n + 1];
        double[] v = new double[m + 1];
        int[] p = new int[m + 1];
        int[] way = new int[m + 1];
        double[] minv = new double[m + 1];
        boolean[] used = new boolean[m + 1];

        for (int i = 1; i <= n; i++) {
            p[0] = i;
            int j0 = 0;
            Arrays.fill(minv, Double.POSITIVE_INFINITY);
            Arrays.fill(used, false);
            do {
                used[j0] = true;
                int i0 = p[j0];
                double delta = Double.POSITIVE_INFINITY;
                int j1 = 0;
                for (int j = 1; j <= m; j++) {
                    if (!used[j]) {
                        double w = Math.max(0.0, weights[i0 - 1][j - 1]);
                        double cur = (maxEntry - w) - u[i0] - v[j];
                        if (cur < minv[j]) {
                            minv[j] = cur;
                            way[j] = j0;
                        }
                        if (minv[j] < delta) {
                            delta = minv[j];
                            j1 = j;
                        }
                    }
                }
                for (int j = 0; j <= m; j++) {
                    if (used[j]) {
                        u[p[j]] += delta;
                        v[j] -= delta;
                    } else {
                        minv[j] -= delta;
                    }
                }
                j0 = j1;
            } while (p[j0] != 0);

            do {
                int j1 = way[j0];
                p[j0] = p[j1];
                j0 = j1;
            } while (j0 != 0);
        }

        for (int j = 1; j <= m; j++) {
            int row = p[j] - 1;
            if (row >= 0 && row < n && weights[row][j - 1] > 0.0) {
                rowToCol[row] = j - 1;
            }
        }
        return rowToCol;
    }
}
