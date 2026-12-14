package dru.fttr.shdars.phy;

import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.config.SimulationConfig.SinrMapping;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dru.fttr.shdars.TestSupport.check;

/** 冻结 AWGN 表后独立抽检衰落。所有输入均未参与拟合，译码器单独运行。 */
public final class FadingLinkCheck {
    private FadingLinkCheck() {}

    private record Sample(int mcs, int sigma, int slot, RuMode mode, int seed, double[] db) {}

    public static void main(String[] args) throws IOException, InterruptedException {
        Path work = Path.of(args[0]), csv = Path.of(args[1]);
        var samples = new ArrayList<Sample>();
        try (var tones = Files.newBufferedWriter(work.resolve("profiles.txt"));
             var cases = Files.newBufferedWriter(work.resolve("profiles.in"))) {
            for (int sigma : new int[]{2,4,6,8}) for (int m = 0; m < 12; m++) {
                var cfg = SimulationConfig.defaults().withTopology(1, 1, 0).withSigmaFsDb(sigma);
                for (int i = 0; i < 8; i++) {
                    int seed = 800000 + 1000 * sigma + 10 * m + i;
                    var truth = new ChannelTruth(cfg, seed);
                    truth.advanceToCycle(0);
                    double[] powers = truth.actualLinearGain()[0];
                    // 工作点覆盖标称 50% 门限附近、3 dB 余量、6 dB 余量及更弱信号。
                    double snr = LinkModelCheck.threshold(m) + new int[]{-1, 0, 3, 6}[i / 2];
                    for (int k = 0; k < 144; k++) powers[k] *= Math.pow(10, snr / 10);
                    for (var mode : RuMode.values()) {
                        int id = samples.size(), slot = i % 4;
                        var plan = Ru242TonePlan.of(mode, slot);
                        tones.write(Integer.toString(id));
                        for (int j = 0; j < 234; j++) {
                            int group = (plan.dataTone(j) + 512) * 144 / 1024;
                            tones.write(" " + (10 * Math.log10(powers[group])));
                        }
                        tones.newLine();
                        cases.write(id+" "+m+" "+snr+" 0 0 "+slot+" "+mode+" 1458 50 "+seed+"\n");
                        double[] db = new double[SinrMapping.values().length];
                        for (var method : SinrMapping.values())
                            db[method.ordinal()] = LinkPerformance.effectiveDb(method, m, plan, powers);
                        samples.add(new Sample(m, sigma, slot, mode, seed, db));
                    }
                }
            }
        }
        var process = new ProcessBuilder(work.resolve("link_reference.exe").toString(),
                work.resolve("matrices.txt").toString(), work.resolve("slots.txt").toString(),
                work.resolve("profiles.txt").toString()).redirectError(ProcessBuilder.Redirect.INHERIT)
                .redirectInput(work.resolve("profiles.in").toFile()).redirectOutput(work.resolve("profiles.out").toFile());
        check(process.start().waitFor() == 0, "fading link reference failed");
        List<String> lines = Files.readAllLines(work.resolve("profiles.out"));
        check(lines.size() == samples.size(), "incomplete fading response");
        double[][] errors = new double[SinrMapping.values().length][2];
        try (var out = Files.newBufferedWriter(csv.resolve("fading_validation.csv"))) {
            out.write("mcs,sigma_db,slot,mode,seed,information_bits,trials,errors,method,effective_db,predicted_per\n");
            for (int id = 0; id < samples.size(); id++) {
                var row = lines.get(id).split(" ");
                check(Integer.parseInt(row[0]) == id && row[1].equals("50"), "unexpected link response");
                int bits = Integer.parseInt(row[3]) * Integer.parseInt(row[4]);
                double observed = Double.parseDouble(row[2]) / 50;
                Sample s = samples.get(id);
                for (var method : SinrMapping.values()) {
                    double db = s.db[method.ordinal()];
                    double predicted = 1 - LinkPerformance.success(s.mcs, db, bits);
                    errors[method.ordinal()][s.mode.ordinal()] += Math.abs(observed - predicted);
                    out.write(s.mcs+","+s.sigma+","+s.slot+","+s.mode+","+s.seed+","+bits+",50,"+row[2]+","
                            +method+","+db+","+predicted+"\n");
                }
            }
        }
        for (var method : SinrMapping.values()) {
            var e = errors[method.ordinal()];
            System.out.printf(Locale.ROOT, "%s fading MAE %.5f (RRU %.5f DRU %.5f)%n", method,
                    (e[0]+e[1])/samples.size(), 2*e[0]/samples.size(), 2*e[1]/samples.size());
        }
        for (double sum : errors[SinrMapping.RBIR.ordinal()]) {
            check(2 * sum / samples.size() <= 0.15, "RBIR fading prediction outside validation budget");
        }
    }
}
