package dru.fttr.shdars.channel15;

import dru.fttr.shdars.traffic.CrnStream;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/** 固定四段命中。每个房间上一轮的八位状态足以预测本轮，不对各段独立抽样。 */
final class CalibratedChannel {
    static final int HITS = 4;
    static final double REDRAW = 0.20;
    static final int[] MASKS = IntStream.range(0, 256).filter(m -> Integer.bitCount(m) == HITS).toArray();
    static final int[] SIZES = {52, 106, 242, 484};
    static final int[] OFFSETS = {0, 16, 24, 28, 30};
    static final int[] BYTES = {500, 1200, 1500, 1000};
    static final int SAMPLES = 2000;
    // 2000 个校准包 × 70 种等概率重抽 × 5（1/5 重抽），精确比较期望包数。
    static final int SCALE = SAMPLES * MASKS.length * 5;
    static final int[][] BLIND = new int[4][120];
    static {
        for (int[] a : BLIND) Arrays.fill(a, SCALE);
    }

    record Point(int cleanSnrDb, int obssDropDb) {}
    final Point point;
    // 下标 (2 * 子块 + 模式) * 30 + 节点；预测表只读，在所有种子之间共享。
    private final int[][][] prediction = new int[MASKS.length + 1][4][120];
    private final int[][][] actual = new int[MASKS.length][4][120];
    private final double[][] hits = new double[MASKS.length][120];

    static int sizeIndex(int col) {
        int node = col % 30;
        return node < 16 ? 0 : node < 24 ? 1 : node < 28 ? 2 : 3;
    }

    static final class State {
        private final SplittableRandom random;
        private int index = MASKS.length; // 初始无报告，只用无条件均值。
        State(int seed, int room) { random = CrnStream.stream(seed, CrnStream.DOMAIN_OBSS, room); }
        int last() { return index; }
        int advance() {
            if (index == MASKS.length || random.nextDouble() < REDRAW)
                index = random.nextInt(MASKS.length);
            return index;
        }
    }

    int[][] forecast(int previous) { return prediction[previous]; }
    double success(int state, int ac, int col) { return actual[state][ac][col] / (double) SAMPLES; }
    double hitFraction(int state, int col) { return hits[state][col]; }

    /** 先对 70 个全带状态的包成功率求平均，再与上一轮位置保持的条件概率加权。 */
    CalibratedChannel(Point point, LocalTable table) {
        this.point = point;
        for (int col = 0; col < 120; col++) {
            for (int ac = 0; ac < 4; ac++) {
                int sum = 0;
                for (int s = 0; s < MASKS.length; s++) {
                    int m = (MASKS[s] >>> (col < 60 ? 0 : 4)) & 15;
                    int i = (ac * 60 + col % 60) * 16 + m;
                    int ok = table.successes[i];
                    if (ok < 0) throw new IllegalArgumentException("incomplete calibration at " + point);
                    actual[s][ac][col] = ok;
                    sum += ok;
                    hits[s][col] = point.obssDropDb == 0 ? 0 : table.hit[(col % 60) * 16 + m];
                }
                prediction[MASKS.length][ac][col] = 5 * sum;
                for (int s = 0; s < MASKS.length; s++)
                    prediction[s][ac][col] = 4 * MASKS.length * actual[s][ac][col] + sum;
            }
        }
    }

    static final class LocalTable {
        final int[] successes = new int[4 * 60 * 16];
        final double[] hit = new double[60 * 16];
        LocalTable() {
            Arrays.fill(successes, -1);
            Arrays.fill(hit, Double.NaN);
        }

        void accept(String[] row, Point point) {
            if (row.length < 11) throw new IllegalArgumentException("incomplete link row at " + point);
            int size = indexOf(SIZES, row[2]);
            int ac = indexOf(BYTES, row[3]);
            int mode = switch (row[4]) {
                case "RRU" -> 0;
                case "DRU" -> 1;
                default -> throw new IllegalArgumentException("invalid RU mode");
            };
            int slot = Integer.parseInt(row[5]), mask = Integer.parseInt(row[6]);
            if (slot < 0 || slot >= OFFSETS[size+1] - OFFSETS[size] || mask < 0 || mask > 15)
                throw new IllegalArgumentException("invalid slot or mask");
            int cell = (30 * mode + OFFSETS[size] + slot) * 16 + mask;
            int id = ac * 960 + cell;
            double q = Double.parseDouble(row[7]), fraction = Double.parseDouble(row[8]);
            int ok = (int) Math.round(q * SAMPLES);
            if (Integer.parseInt(row[10]) != SAMPLES || Integer.parseInt(row[9]) != SAMPLES - ok
                    || successes[id] >= 0 || !(q >= 0 && q <= 1) || Math.abs(q * SAMPLES - ok) > 1e-6
                    || !(fraction >= 0 && fraction <= 1) || (Double.isFinite(hit[cell]) && hit[cell] != fraction))
                throw new IllegalArgumentException("duplicate or invalid link at " + point + ", cell " + id);
            successes[id] = ok;
            hit[cell] = fraction;
        }
    }

    private static int indexOf(int[] values, String value) {
        int key = Integer.parseInt(value);
        for (int i = 0; i < values.length; i++) if (values[i] == key) return i;
        throw new IllegalArgumentException("invalid dimension: " + value);
    }

    static List<CalibratedChannel> load(Path path) throws IOException {
        Map<Point,LocalTable> data = new LinkedHashMap<>();
        for (int snr : new int[]{22, 25, 28})
            for (int drop : new int[]{0, 1, 3, 6, 9})
                data.put(new Point(snr, drop), new LocalTable());
        try (var reader = Files.newBufferedReader(path)) {
            String header = reader.readLine();
            if (header == null || !header.startsWith("snr_db,drop_db,ru,bytes,mode,slot,mask,success,hit_fraction,errors,trials"))
                throw new IllegalArgumentException("invalid channel15 PHY header: " + header);
            for (String line; (line = reader.readLine()) != null;) {
                String[] row = line.split(",", 12);
                if (row.length < 11) throw new IllegalArgumentException("truncated calibration row");
                Point point = new Point(Integer.parseInt(row[0]), Integer.parseInt(row[1]));
                LocalTable table = data.get(point);
                if (table == null) throw new IllegalArgumentException("unexpected point: " + point);
                table.accept(row, point);
            }
        }
        return data.entrySet().stream().map(e -> new CalibratedChannel(e.getKey(), e.getValue())).toList();
    }
}
