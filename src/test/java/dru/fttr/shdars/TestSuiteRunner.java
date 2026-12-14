package dru.fttr.shdars;

import dru.fttr.shdars.channel.ChannelAndTrafficTest;
import dru.fttr.shdars.channel.FadingStatisticsTest;
import dru.fttr.shdars.channel.InterferenceMaskTest;
import dru.fttr.shdars.dba.PonBudgetTest;
import dru.fttr.shdars.dba.PonMicroframeDbaTest;
import dru.fttr.shdars.mac.OfdmTimingTest;
import dru.fttr.shdars.phy.RuTreeAndEesmTest;
import dru.fttr.shdars.phy.Ru242TonePlanTest;
import dru.fttr.shdars.phy.LinkModelCheck;
import dru.fttr.shdars.scheduler.SubblockTreeOptimizerTest;
import dru.fttr.shdars.simulator.EndToEndClosedLoopTest;

/**
 * 先检查可手算的确定性光侧模型，再回归无线与集成路径。
 */
public final class TestSuiteRunner {
    private TestSuiteRunner() {}

    public static void main(String[] args) {
        long t0 = System.nanoTime();
        PonMicroframeDbaTest.runAll();
        PonBudgetTest.runAll();
        System.out.println("[PASS] PON cycle budgets, causal grants and frame conservation");

        Ru242TonePlanTest.runAll();
        OfdmTimingTest.runAll();
        System.out.println("[PASS] RU242 data/pilot indices, orthogonality and six layouts");

        FadingStatisticsTest.runAll();
        InterferenceMaskTest.runAll();
        ChannelAndTrafficTest.runAll();
        System.out.println("[PASS] channel & traffic tests");

        RuTreeAndEesmTest.runAll();
        LinkModelCheck.runAll();
        dru.fttr.shdars.phy.McsSelectionTest.runAll();
        System.out.println("[PASS] phy (RU242, common power, legacy, RBIR, TARGET_PER and FIXED_8) tests");

        dru.fttr.shdars.traffic.TrafficProcessTest.runAll();
        dru.fttr.shdars.mac.RetryAccountingTest.runAll();
        System.out.println("[PASS] traffic processes, partial MPDU retry, limits and FIFO");

        dru.fttr.shdars.scheduler.LayoutMatcherTest.runAll();
        dru.fttr.shdars.scheduler.CausalSchedulerTest.runAll();
        SubblockTreeOptimizerTest.runAll();
        System.out.println("[PASS] scheduler (causal 80/160 MHz, exhaustive layouts & reference optimizer) tests");

        EndToEndClosedLoopTest.runAll();
        dru.fttr.shdars.simulator.StudyReplayTest.runAll();
        System.out.println("[PASS] simulator (paired radio replay & accounting) tests");

        dru.fttr.shdars.channel15.ResourceOptimizerTest.runAll();
        dru.fttr.shdars.channel15.Channel15Test.runAll();
        System.out.println("[PASS] channel15 (exact allocation, mask forecast, traffic, retry & paired grants)");

        System.out.printf(java.util.Locale.ROOT,
                "All modular FTTR verification suites passed in %.2f s%n",
                (System.nanoTime() - t0) * 1e-9);
    }
}
