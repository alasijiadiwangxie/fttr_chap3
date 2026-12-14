package dru.fttr.shdars.phy;

import dru.fttr.shdars.config.SimulationConfig.SinrMapping;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** 有限星座互信息和独立 LDPC 链路参考曲线。功率比用线性单位，表格横轴为每流 dB。 */
public final class LinkPerformance {
    private static final int[] CONSTELLATION = {0,1,1,2,2,3,3,3,4,4,5,5};
    private static final double[][] MI = loadInformation();
    private static final Curve[] CURVES = loadCurves();

    private LinkPerformance() {}

    public static final int REFERENCE_BITS = 1458 * 8;
    public static final double TARGET_PER = 0.10;

    /** 平坦、无干扰的长期每流 SNR。所有档均不达标时保留终端并退到最低档。 */
    public static int selectMcs(double nominalDb) {
        for (int level = CURVES.length - 1; level > 0; level--) {
            if (success(level, nominalDb, REFERENCE_BITS) >= 1 - TARGET_PER) return level;
        }
        return 0;
    }

    public static boolean outsideCurve(int mcs, double db) {
        Curve curve = CURVES[mcs];
        return db < curve.minDb || db > curve.minDb + 0.25 * (curve.success.length - 1);
    }

    private static List<String[]> rows(String file) {
        var stream = LinkPerformance.class.getResourceAsStream("/phy/" + file);
        if (stream == null) throw new IllegalStateException("Missing PHY table " + file);
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.US_ASCII))) {
            return reader.lines().skip(1).map(line -> line.split(",")).toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static double[][] loadInformation() {
        var rows = rows("rbir.csv");
        if (rows.size() != 651) throw new IllegalStateException("incomplete RBIR table");
        double[][] result = new double[6][rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            String[] row = rows.get(i);
            if (Math.abs(Double.parseDouble(row[0]) - (i-200)/10.0) > 1e-9)
                throw new IllegalStateException("unexpected RBIR grid");
            for (int j = 0; j < result.length; j++) {
                double value = Double.parseDouble(row[1+j]);
                if (!Double.isFinite(value) || value < 0 || (i > 0 && value < result[j][i-1]))
                    throw new IllegalStateException("nonmonotone RBIR");
                result[j][i] = value;
            }
        }
        return result;
    }

    private record Curve(double minDb, double[] success, int referenceBits) {}

    private static Curve[] loadCurves() {
        var rows = rows("awgn.csv");
        var out = new Curve[CONSTELLATION.length];
        for (int i = 0; i < out.length; i++) {
            int mcs = i;
            var group = rows.stream().filter(row -> Integer.parseInt(row[0]) == mcs).toList();
            if (group.size() < 2) throw new IllegalStateException("missing AWGN curve for MCS " + mcs);
            int bits = Integer.parseInt(group.get(0)[3]);
            double min = Double.parseDouble(group.get(0)[1]);
            double[] success = new double[group.size()];
            for (int k = 0; k < success.length; k++) {
                String[] row = group.get(k);
                double p = Double.parseDouble(row[2]);
                if (!(p >= 0 && p <= 1) || (k > 0 && p < success[k-1]) || bits <= 0
                        || Integer.parseInt(row[3]) != bits || Double.parseDouble(row[1]) != min + k * 0.25) {
                    throw new IllegalStateException("inconsistent AWGN samples for MCS " + mcs);
                }
                success[k] = p;
            }
            out[i] = new Curve(min, success, bits);
        }
        return out;
    }

    private static double interpolate(double[] ys, double index) {
        if (index <= 0) return ys[0];
        if (index >= ys.length - 1) return ys[ys.length - 1];
        int i = (int) index;
        return ys[i] + (index - i) * (ys[i+1] - ys[i]);
    }

    public static double success(int mcs, double db, int packetBits) {
        Curve c = CURVES[mcs];
        if (packetBits <= 0 || !Double.isFinite(db)) throw new IllegalArgumentException("invalid packet or SNR");
        double reference = interpolate(c.success, 4 * (db - c.minDb));
        if (reference == 0 || reference == 1) return reference;
        return Math.pow(reference, (double) packetBits / c.referenceBits);
    }

    public static double information(int mcs, double db) {
        double[] table = MI[CONSTELLATION[mcs]];
        if (db < -20) return table[0] * Math.pow(10, (db + 20) / 10);
        return interpolate(table, 10 * db + 200);
    }

    public static double inverseDb(int mcs, double info) {
        double[] table = MI[CONSTELLATION[mcs]];
        if (info <= table[0]) return -20 + 10 * Math.log10(Math.max(info, 1e-30) / table[0]);
        if (info >= table[table.length - 1]) return 45;
        int j = Arrays.binarySearch(table, info);
        if (j >= 0) return (j - 200) * 0.1;
        j = -j-1;
        return (j - 201 + (info - table[j-1]) / (table[j] - table[j-1])) * 0.1;
    }

    /** 参考对照与系统仿真共用的映射。全带平坦时绕开有限星座的饱和平台。 */
    public static double effectiveDb(SinrMapping method, int mcs, Ru242TonePlan plan, double[] ratios) {
        double low = Double.POSITIVE_INFINITY, high = 0;
        for (int i = 0; i < plan.groupCount(); i++) {
            double v = ratios[plan.group(i)];
            low = Math.min(low, v);
            high = Math.max(high, v);
        }
        if (low == high) return 10 * Math.log10(low);
        double beta = EesmSinrModel.EESM_BETA[mcs];
        double sum = 0;
        for (int i = 0; i < plan.groupCount(); i++) {
            double v = ratios[plan.group(i)];
            sum += plan.weight(i) * switch (method) {
                case RBIR -> information(mcs, 10 * Math.log10(v));
                case EESM -> Math.exp((low - v) / beta);
                case CESM -> Math.log1p(v);
            };
        }
        double mean = sum / plan.node.size().dataTones;
        return switch (method) {
            case EESM -> 10 * Math.log10(low - beta * Math.log(mean));
            case CESM -> 10 * Math.log10(Math.expm1(mean));
            case RBIR -> Math.min(10 * Math.log10(high), Math.max(10 * Math.log10(low), inverseDb(mcs, mean)));
        };
    }
}
