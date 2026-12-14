package dru.fttr.shdars.phy;

import dru.fttr.shdars.config.SimulationConfig.SinrMapping;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

/** 导出独立译码器所需的音调位置，或检验留出的码字仿真样本。两者都不依赖调度结果。 */
public final class LinkModelCheck {
    private LinkModelCheck() {}

    // ns-3.47 AwgnErrorTableLdpc1458 线性插值得到的 50% 交点，仅用于量级核查。
    private static final double[] EXTERNAL_DB = {-0.94,2.07,4.57,7.55,10.61,14.78,16.15,17.65,21.29,23.09,26.38,28.43};

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("slots <file> or validate <csv-directory>");
        if (args[0].equals("slots")) {
            try (var out = Files.newBufferedWriter(Path.of(args[1]))) {
                for (var mode : RuMode.values()) for (int i = 0; i < 4; i++) {
                    var plan = Ru242TonePlan.of(mode, i);
                    out.write(mode + " " + i);
                    for (int j = 0; j < 234; j++) out.write(" " + ((plan.dataTone(j) + 512) / 256));
                    out.newLine();
                }
            }
        } else if (args[0].equals("validate")) {
            validate(Path.of(args[1]));
        } else throw new IllegalArgumentException("unknown action");
    }

    public static void runAll() {
        near(29.45913, LinkPerformance.inverseDb(9, 0.75 * LinkPerformance.information(9, 34.223646)
                + 0.25 * LinkPerformance.information(9, 28.223646)), 0.005, "256-QAM direct quadrature");
        for (int m = 0; m < 12; m++) {
            double previous = 0;
            for (int k = -100; k <= 360; k++) {
                double db = k / 10.0;
                double p = LinkPerformance.success(m, db, 12000);
                check(p >= previous && p <= 1, "PER must decrease at higher SNR");
                check(p <= LinkPerformance.success(m, db, 2048), "length correction");
                previous = p;
            }
            double threshold = threshold(m);
            near(EXTERNAL_DB[m], threshold, 2, "external 1458-byte PER50 scale, MCS " + m);
            double[] ratios = new double[144];
            java.util.Arrays.fill(ratios, Math.pow(10, threshold / 10));
            for (var method : SinrMapping.values()) for (var mode : RuMode.values()) {
                near(threshold, LinkPerformance.effectiveDb(method, m, Ru242TonePlan.of(mode, 0), ratios),
                        1e-10, "flat channel identity");
            }
        }
    }

    static double threshold(int mcs) {
        double lo = -10, hi = 40;
        for (int i = 0; i < 40; i++) {
            double mid = 0.5 * (lo + hi);
            if (LinkPerformance.success(mcs, mid, 1458 * 8) > 0.5) hi = mid;
            else lo = mid;
        }
        return (lo + hi) / 2;
    }

    private static final class Errors {
        private int n;
        private double sumAbs, sum;
        void add(double difference) { n++; sumAbs += Math.abs(difference); sum += difference; }
        double mae() { return sumAbs / n; }
        double bias() { return sum / n; }
    }

    private static void validate(Path csv) throws IOException {
        var all = new EnumMap<SinrMapping, Map<String, Errors>>(SinrMapping.class);
        for (var m : SinrMapping.values()) all.put(m, new java.util.TreeMap<>());
        double[] ratios = new double[144];
        int clean = 0, train = 0;
        try (var out = Files.newBufferedWriter(csv.resolve("link_predictions.csv"))) {
            out.write("sample,method,effective_db,observed_per,predicted_per\n");
            var lines = Files.readAllLines(csv.resolve("link_samples.csv"));
            for (int n = 1; n < lines.size(); n++) {
                String[] r = lines.get(n).split(",");
                if (r[0].equals("train")) { train++; continue; }
                if (r[0].equals("clean")) {
                    check(Integer.parseInt(r[9]) == 0, "noise-free decoding failed");
                    clean++;
                    continue;
                }
                int mcs = Integer.parseInt(r[1]);
                double db = Double.parseDouble(r[2]), drop = Double.parseDouble(r[3]);
                int mask = Integer.parseInt(r[4]);
                var plan = Ru242TonePlan.of(RuMode.valueOf(r[6]), Integer.parseInt(r[5]));
                int bits = Integer.parseInt(r[10]);
                double per = Double.parseDouble(r[9]) / Double.parseDouble(r[8]);
                for (int g = 0; g < ratios.length; g++) {
                    boolean hit = (mask & (1 << (g / 36))) != 0;
                    ratios[g] = Math.pow(10, (db - (hit ? drop : 0)) / 10);
                }
                for (var method : SinrMapping.values()) {
                    double eff = LinkPerformance.effectiveDb(method, mcs, plan, ratios);
                    // 独立译码器发送整码字。比较相同的信息比特数，系统仿真才外推至净包长。
                    double predicted = 1 - LinkPerformance.success(mcs, eff, bits);
                    out.write(n + "," + method + "," + eff + "," + per + "," + predicted + "\n");
                    var errors = all.get(method);
                    errors.computeIfAbsent(r[0], key -> new Errors()).add(predicted - per);
                    if (r[0].equals("partial")) {
                        errors.computeIfAbsent(r[6], key -> new Errors()).add(predicted - per);
                        errors.computeIfAbsent("hit_" + Integer.bitCount(mask), key -> new Errors()).add(predicted - per);
                    }
                }
            }
        }
        check(clean == 24 && train == 204, "incomplete reference sweep");
        SinrMapping best = null;
        double lowest = Double.POSITIVE_INFINITY;
        try (var out = Files.newBufferedWriter(csv.resolve("link_validation.csv"))) {
            out.write("method,subset,cases,mae,bias\n");
            for (var entry : all.entrySet()) {
                var e = entry.getValue();
                for (var subset : e.entrySet()) {
                    var v = subset.getValue();
                    out.write(entry.getKey()+","+subset.getKey()+","+v.n+","+v.mae()+","+v.bias()+"\n");
                }
                Errors a = e.get("awgn"), p = e.get("partial");
                check(a.n == 36 && p.n == 768 && e.get("RRU").n == 384 && e.get("DRU").n == 384,
                        "incomplete independent test set");
                System.out.printf(Locale.ROOT, "%s AWGN %.4f partial %.4f bias %.4f RRU %.4f DRU %.4f%n",
                        entry.getKey(), a.mae(), p.mae(), p.bias(), e.get("RRU").mae(), e.get("DRU").mae());
                if (a.mae() <= .10 && p.mae() <= .10 && Math.abs(p.bias()) <= .06
                        && e.get("RRU").mae() <= .15 && e.get("DRU").mae() <= .15 && p.mae() < lowest) {
                    best = entry.getKey();
                    lowest = p.mae();
                }
            }
        }
        check(best != null, "no mapping passed the link validation");
        runAll();
        System.out.println("Selected by independent PER error: " + best);
    }
}
