package dru.fttr.shdars;

import dru.fttr.shdars.channel.ChannelAndTrafficTest;
import dru.fttr.shdars.dba.PonMicroframeDbaTest;
import dru.fttr.shdars.phy.RuTreeAndEesmTest;
import dru.fttr.shdars.scheduler.SubblockTreeOptimizerTest;
import dru.fttr.shdars.simulator.EndToEndClosedLoopTest;

/**
 * 模块化单元测试总入口（依次执行 channel / phy / scheduler / dba / simulator 五层校验）。
 */
public final class TestSuiteRunner {
    private TestSuiteRunner() {}

    public static void main(String[] args) {
        long t0 = System.nanoTime();
        ChannelAndTrafficTest.runAll();
        System.out.println("[PASS] channel & traffic tests");

        RuTreeAndEesmTest.runAll();
        System.out.println("[PASS] phy (802.11bn RU/DRU tree, LPI PSD & unified EESM) tests");

        SubblockTreeOptimizerTest.runAll();
        System.out.println("[PASS] scheduler (Hungarian + bidirectional Tree-DP & zero flat bias) tests");

        PonMicroframeDbaTest.runAll();
        System.out.println("[PASS] dba (unbiased/risk pre-grant & 125us microframe conservation) tests");

        EndToEndClosedLoopTest.runAll();
        System.out.println("[PASS] simulator (5-scheme closed-loop CRN & optical backpressure) tests");

        System.out.printf(java.util.Locale.ROOT,
                "All modular SH-DARS verification suites passed in %.2f s%n",
                (System.nanoTime() - t0) * 1e-9);
    }
}
