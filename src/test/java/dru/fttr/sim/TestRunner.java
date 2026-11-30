package dru.fttr.sim;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

public final class TestRunner {
    public static void main(String[] args) throws Exception {
        testFadingNormalization();
        testAlgorithmSetContainsOnlyBenchmarkAndCdrs();
        testChannelSnapshotHas36BinsAndReportedActualMismatch();
        testDruMaskIsFractionalAndDistributedAcross36Bins();
        testRruMasksUseExactEquivalentBinsAndIncludeRru996();
        testResourceRulesIncludeRru996AndDru26WithoutDru996();
        testOverheadOnlyAppliesToDru();
        testDefaultParametersUseCredibleDruCalibration();
        testDefaultPonBandwidthPoolUsesTenGigabitRate();
        testDarsPriorityFactorsUseModerateLinearWeights();
        testDruPowerGainIsBoundedForModerateAdvantage();
        testTrafficLoadScaleCanDisableGeneratedTraffic();
        testPriorityOfferedRatesMatchTargetTrafficModel();
        testModeSwitchMarginRequiresClearDruAdvantage();
        testRruEffectiveSinrUsesAssignedMask();
        testRruActualReliabilityHasStaDensityPenalty();
        testRruPredictedReliabilityHasStaDensityPenalty();
        testPregrantBookkeepingUsesExpectedServedBits();
        testBaselineQueueSchedulerChoosesSmallestSufficientRru();
        testBaselineQueueSchedulerChoosesRru996ForLargeQueue();
        testDruAwareSchedulerSelectsOneModePerWifiCycle();
        testCdrsUsesFineGrainedRuForVoBacklog();
        testCdrsCanScheduleLongWaitingLowerPriorityByUtility();
        testLowSigmaCdrsKeepsVoViDelayLowWithLinearPriority();
        testExpectedServedBitsDoesNotExceedCompletablePacketBits();
        testWirelessSchedulerUsesActualSinrForTransmission();
        testMetricAggregationSeparatesOverAndUnderGrant();
        testBenchmarkPregrantUsesTheoreticalScheduledBits();
        testPonBudgetPrioritizesVoBeforeViWithTenGigabitPool();
        testPonPregrantServesPredictedArrivalsForBothAlgorithms();
        testOpticalGrantCreditCarriesAcrossCycles();
        testStaConsumeBitsDoesNotPartiallyConsumePackets();
        testLoadMetricsAggregation();
        testConfigCanSweepStaCount();
        testFrequencyCliCanIncreaseStaPerSfuWithoutLoadScale();
        testSummaryAggregation();
        testResultsWriterEmitsOnlyCsv();
        System.out.println("All TestRunner checks passed");
    }

    private static void testFadingNormalization() {
        ChannelModel model = new ChannelModel(new Random(7), SimConfig.defaults().withSigmaFsDb(8.0));
        double[] fading = model.normalizedFading(36);
        assertEquals(36, fading.length, "fading bin count");
        assertNear(0.0, MathUtil.mean(fading), 1e-9, "fading mean");
        assertNear(8.0, MathUtil.std(fading), 1e-9, "fading std");
    }

    private static void testAlgorithmSetContainsOnlyBenchmarkAndCdrs() {
        String[] names = Arrays.stream(AlgorithmType.values())
                .map(Enum::name)
                .toArray(String[]::new);
        assertArrayEquals(new String[] {"BENCHMARK", "CDRS"}, names,
                "simulator should expose only the requested benchmark and CDRS algorithms");
    }

    private static void testChannelSnapshotHas36BinsAndReportedActualMismatch() {
        SimConfig config = SimConfig.defaults().withSigmaFsDb(8.0);
        SimulationState state = SimulationState.create(config, new Random(11));
        ChannelModel model = new ChannelModel(new Random(12), config);
        ChannelModel.CycleSinr snapshot = model.generateCycle(state);
        Sta sta0 = state.allStas().get(0);
        Sta sta1 = state.allStas().get(1);
        assertEquals(36, snapshot.actualSinrBySta[sta0.id].length, "actual SINR bin count");
        assertNear(8.0, MathUtil.std(fadingOnly(snapshot.actualSinrBySta[sta0.id], sta0.baseSinrDb)), 1e-9,
                "actual fading std follows sigma_fs");
        assertTrue(meanAbsDiff(snapshot.reportedSinrBySta[sta0.id], snapshot.actualSinrBySta[sta0.id]) > 0.1,
                "reported SINR should differ from actual SINR when sigma_fs > 0");
        assertTrue(meanAbsDiff(
                fadingOnly(snapshot.actualSinrBySta[sta0.id], sta0.baseSinrDb),
                fadingOnly(snapshot.actualSinrBySta[sta1.id], sta1.baseSinrDb)) < 8.0,
                "same-SFU STAs should retain a common fading component");
    }

    private static void testDruMaskIsFractionalAndDistributedAcross36Bins() {
        double[] mask = ResourceMask.druMask(26);
        assertEquals(36, mask.length, "DRU mask length");
        double min = Arrays.stream(mask).min().orElse(0.0);
        assertTrue(min > 0.0, "DRU26 mask must touch every 26-tone equivalent bin");
        assertNear(1.0 / 36.0, mask[0], 1e-12, "DRU26 per-bin weight");
        assertNear(1.0, MathUtil.sum(mask), 1e-9, "DRU26 mask weight sum");
        assertNear(18.0, MathUtil.sum(ResourceMask.druMask(484)), 1e-9, "DRU484 mask weight sum");
    }

    private static void testRruMasksUseExactEquivalentBinsAndIncludeRru996() {
        double[] rru242 = ResourceMask.rruMaskAt(9.0, 242, 36);
        assertNear(9.0, MathUtil.sum(rru242), 1e-9, "RRU242 covers 9 equivalent bins");
        assertNear(0.0, rru242[8], 1e-9, "RRU242 starts at requested bin");
        assertNear(1.0, rru242[9], 1e-9, "RRU242 first occupied bin");
        assertNear(0.0, rru242[18], 1e-9, "RRU242 ends after 9 bins");

        double[] rru996 = ResourceMask.rruMaskAt(0.0, 996, 36);
        assertNear(36.0, MathUtil.sum(rru996), 1e-9, "RRU996 covers the whole 80 MHz channel");
        for (double value : rru996) {
            assertNear(1.0, value, 1e-9, "RRU996 occupies every bin");
        }
        assertTrue(ResourceMask.canPlaceRru(35.0, 26, 36), "RRU26 can start at the last bin");
        assertTrue(!ResourceMask.canPlaceRru(35.1, 26, 36), "RRU26 cannot overrun the channel");
    }

    private static void testResourceRulesIncludeRru996AndDru26WithoutDru996() {
        assertArrayEquals(new int[] {26, 52, 106, 242, 484, 996}, ResourceRules.RRU_SIZES,
                "RRU candidate sizes");
        assertArrayEquals(new int[] {26, 52, 106, 242, 484}, ResourceRules.DRU_SIZES,
                "DRU candidate sizes");
        assertTrue(ResourceRules.allowedRuSizes(ModePair.RRU_ONLY, ResourceMode.RRU, 0).contains(996),
                "RRU-only mode must allow RRU996");
        assertTrue(!ResourceRules.allowedRuSizes(ModePair.DRU_ONLY, ResourceMode.DRU, 0).contains(996),
                "DRU mode must not allow DRU996 in the first version");
    }

    private static void testOverheadOnlyAppliesToDru() {
        SimConfig config = SimConfig.defaults();
        double rru = LinkModel.expectedServedBits(ResourceMode.RRU, 1000.0, 0.8, config);
        double dru = LinkModel.expectedServedBits(ResourceMode.DRU, 1000.0, 0.8, config);
        assertNear(800.0, rru, 1e-9, "RRU served bits have no DRU overhead");
        assertNear(784.0, dru, 1e-9, "DRU served bits include 2 percent overhead");
    }

    private static void testDefaultParametersUseCredibleDruCalibration() {
        SimConfig config = SimConfig.defaults();
        assertNear(0.4, config.rhoRru, 1e-12, "RRU frequency selectivity penalty remains unchanged");
        assertNear(0.24, config.rhoDru, 1e-12, "DRU retains residual selectivity sensitivity");
        assertNear(0.95, config.druPenaltyDb, 1e-12, "DRU implementation penalty");
        assertNear(0.02, config.druOverheadRatio, 1e-12, "DRU overhead remains unchanged");
        assertNear(2.2, config.sigmoidSlopeDb, 1e-12, "success curve should avoid hard saturation");
        assertNear(19.0, config.mcsThresholdDb, 1e-12, "MCS threshold is calibrated for moderate reliability");
        assertNear(0.35, config.rruDensityPenaltyDbPerExtraSta, 1e-12,
                "Benchmark RRU density penalty is credible but not excessive");
    }

    private static void testDefaultPonBandwidthPoolUsesTenGigabitRate() {
        SimConfig config = SimConfig.defaults();
        assertNear(10_000_000_000.0, config.ponUpstreamRateBps, 1e-9,
                "PON upstream bandwidth pool should use XGS-PON 10G rate");
        assertNear(10_000_000.0, config.ponBudgetBitsPerWifiCycle(), 1e-9,
                "one 1 ms Wi-Fi scheduling cycle should expose 10 Mbit of PON budget");
    }

    private static void testDarsPriorityFactorsUseModerateLinearWeights() {
        assertNear(6.0, PriorityClass.VO.darsPriorityFactor(), 1e-12, "VO DARS priority factor");
        assertNear(3.0, PriorityClass.VI.darsPriorityFactor(), 1e-12, "VI DARS priority factor");
        assertNear(1.6, PriorityClass.BE.darsPriorityFactor(), 1e-12, "BE DARS priority factor");
        assertNear(1.0, PriorityClass.BK.darsPriorityFactor(), 1e-12, "BK DARS priority factor");
        assertNear(2.0, PriorityClass.VO.darsPriorityFactor() / PriorityClass.VI.darsPriorityFactor(),
                1e-12, "DARS should give VO a clearer priority over VI");
    }

    private static void testModeSwitchMarginRequiresClearDruAdvantage() {
        SimConfig config = SimConfig.defaults();
        assertNear(0.06, config.modeSwitchMarginRatio, 1e-12,
                "CDRS should require a clear DRU score advantage before switching modes");
    }

    private static void testDruPowerGainIsBoundedForModerateAdvantage() {
        assertNear(3.0, LinkModel.druPowerGainDb(26), 1e-12, "DRU26 PSD/frequency-diversity gain");
        assertNear(2.2, LinkModel.druPowerGainDb(52), 1e-12, "DRU52 PSD/frequency-diversity gain");
        assertNear(1.6, LinkModel.druPowerGainDb(106), 1e-12, "DRU106 PSD/frequency-diversity gain");
        assertNear(1.0, LinkModel.druPowerGainDb(242), 1e-12, "DRU242 PSD/frequency-diversity gain");
        assertNear(0.5, LinkModel.druPowerGainDb(484), 1e-12, "DRU484 PSD/frequency-diversity gain");
        assertNear(0.0, LinkModel.druPowerGainDb(996), 1e-12, "first version does not model DRU996");
    }

    private static void testTrafficLoadScaleCanDisableGeneratedTraffic() {
        SimConfig config = SimConfig.defaults().withTrafficLoadScale(0.0);
        SimulationState state = SimulationState.create(config, new Random(31));
        TrafficGenerator.generateForCycle(state, config, new Random(32), 0);

        assertNear(0.0, state.totalQueueBits(), 1e-9,
                "zero traffic load scale should disable generated packet arrivals");
    }

    private static void testPriorityOfferedRatesMatchTargetTrafficModel() {
        assertNear(15_000_000.0, PriorityClass.VO.offeredRateBps, 1e-9, "VO offered rate");
        assertNear(20_000_000.0, PriorityClass.VI.offeredRateBps, 1e-9, "VI offered rate");
        assertNear(20_000_000.0, PriorityClass.BE.offeredRateBps, 1e-9, "BE offered rate");
        assertNear(15_000_000.0, PriorityClass.BK.offeredRateBps, 1e-9, "BK offered rate");
    }

    private static void testRruEffectiveSinrUsesAssignedMask() {
        SimConfig config = SimConfig.defaults();
        double[] sinr = new double[36];
        Arrays.fill(sinr, 18.0);
        for (int i = 0; i < 9; i++) {
            sinr[i] = 32.0;
        }
        double[] highMask = ResourceMask.rruMaskAt(0.0, 242, 36);
        double[] lowMask = ResourceMask.rruMaskAt(18.0, 242, 36);
        double highEff = LinkModel.effectiveSinr(ResourceMode.RRU, sinr, highMask, config);
        double lowEff = LinkModel.effectiveSinr(ResourceMode.RRU, sinr, lowMask, config);
        assertTrue(highEff > lowEff + 10.0, "RRU effective SINR must depend on assigned contiguous mask");
    }

    private static void testRruActualReliabilityHasStaDensityPenalty() {
        SimConfig sparse = SimConfig.defaults().withStaPerSfu(4);
        SimConfig dense = SimConfig.defaults().withStaPerSfu(16);
        assertNear(24.0, LinkModel.actualReliabilitySinr(ResourceMode.RRU, 24.0, sparse), 1e-9,
                "sparse RRU has no density penalty");
        assertTrue(LinkModel.actualReliabilitySinr(ResourceMode.RRU, 24.0, dense) < 24.0,
                "dense RRU actual reliability is penalized");
        assertNear(24.0, LinkModel.actualReliabilitySinr(ResourceMode.DRU, 24.0, dense), 1e-9,
                "DRU actual reliability is not penalized by RRU contention term");
    }

    private static void testRruPredictedReliabilityHasStaDensityPenalty() {
        SimConfig dense = SimConfig.defaults().withStaPerSfu(16);
        double predictedRru = LinkModel.predictedReliabilitySinr(ResourceMode.RRU, 24.0, dense);
        double actualRru = LinkModel.actualReliabilitySinr(ResourceMode.RRU, 24.0, dense);
        assertNear(actualRru, predictedRru, 1e-9,
                "DARS prediction should include the same RRU density penalty used by actual reliability");
        assertNear(24.0, LinkModel.predictedReliabilitySinr(ResourceMode.DRU, 24.0, dense), 1e-9,
                "DRU prediction is not penalized by the RRU density term");
    }

    private static void testPregrantBookkeepingUsesExpectedServedBits() {
        CycleBookkeeper bookkeeper = new CycleBookkeeper(1, 1);
        bookkeeper.recordWirelessSchedule(0, 0, PriorityClass.VO, 3000.0, 2700.0);
        CycleBookkeeper.CycleData cycle1 = bookkeeper.advanceToCycle(1);
        assertNear(3000.0, cycle1.pregrantNewBits[0][PriorityClass.VO.index()], 1e-9,
                "pregrant(t+1) must use expectedServedBits(t), not resource theoretical goodput");
        assertNear(2700.0, cycle1.actualNewArrivalBits[0][PriorityClass.VO.index()], 1e-9,
                "actualArrival(t+1) from actualSuccessfulBits(t)");
    }

    private static void testBaselineQueueSchedulerChoosesSmallestSufficientRru() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        SimulationState state = SimulationState.create(config, new Random(3));
        Sta sta = state.allStas().get(0);
        sta.enqueueForTest(new Packet(sta.priority, 0, 3000));
        double[][] sinrBySta = flatSinr(state, 30.0);
        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(4));
        ScheduleResult result = scheduler.schedule(AlgorithmType.BENCHMARK, state, sinrBySta, 1);
        Allocation allocation = firstAllocation(result);
        assertEquals(ResourceMode.RRU, allocation.mode, "Baseline 1 uses RRU");
        assertEquals(26, allocation.ruSize, "Baseline 1 chooses the smallest RRU that can serve the queue");
        assertNear(3000.0, result.expectedServedBits[sta.sfuIndex][sta.priority.index()], 1e-6,
                "expectedServedBits is capped by queue demand");
    }

    private static void testBaselineQueueSchedulerChoosesRru996ForLargeQueue() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        SimulationState state = SimulationState.create(config, new Random(5));
        Sta sta = state.allStas().get(0);
        for (int i = 0; i < 1_000; i++) {
            sta.enqueueForTest(new Packet(sta.priority, 0, sta.priority.packetBits()));
        }
        double[][] sinrBySta = flatSinr(state, 30.0);
        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(6));
        ScheduleResult result = scheduler.schedule(AlgorithmType.BENCHMARK, state, sinrBySta, 1);
        Allocation allocation = firstAllocation(result);
        assertEquals(996, allocation.ruSize, "Baseline 1 chooses RRU996 when demand exceeds smaller RUs");
    }

    private static void testDruAwareSchedulerSelectsOneModePerWifiCycle() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1).withSigmaFsDb(8.0);
        SimulationState state = SimulationState.create(config, new Random(7));
        for (Sta sta : state.allStas()) {
            sta.enqueueForTest(new Packet(sta.priority, 0, sta.priority.packetBits()));
        }
        double[][] sinrBySta = flatSinr(state, 24.0);
        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(8));
        ScheduleResult result = scheduler.schedule(AlgorithmType.CDRS, state, sinrBySta, 1);
        assertTrue(result.modePair == ModePair.RRU_ONLY || result.modePair == ModePair.DRU_ONLY,
                "DRU/RRU-aware scheduler chooses one mode for the whole Wi-Fi cycle");
        for (SubblockPlan plan : result.subblockPlans) {
            for (Allocation allocation : plan.allocations) {
                assertEquals(result.modePair.modeAt(0), allocation.mode,
                        "all allocations in a Wi-Fi cycle use the selected mode");
            }
        }
    }

    private static void testCdrsUsesFineGrainedRuForVoBacklog() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        SimulationState state = SimulationState.create(config, new Random(22));
        int backloggedVo = 0;
        for (Sta sta : state.allStas()) {
            if (sta.priority != PriorityClass.VO || backloggedVo >= 12) {
                continue;
            }
            for (int i = 0; i < 20; i++) {
                sta.enqueueForTest(new Packet(PriorityClass.VO, 0, PriorityClass.VO.packetBits()));
            }
            backloggedVo++;
        }

        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(23));
        ScheduleResult result = scheduler.schedule(AlgorithmType.CDRS, state, flatSinr(state, 32.0), 5);

        int voAllocations = 0;
        int largestVoRu = 0;
        for (SubblockPlan plan : result.subblockPlans) {
            for (Allocation allocation : plan.allocations) {
                if (allocation.sta.priority == PriorityClass.VO) {
                    voAllocations++;
                    largestVoRu = Math.max(largestVoRu, allocation.ruSize);
                }
            }
        }
        assertTrue(voAllocations >= 8, "CDRS should serve multiple high-priority VO STAs per cycle");
        assertTrue(largestVoRu <= 106, "CDRS should prefer fine-grained RU allocations for VO delay control");
    }

    private static void testCdrsCanScheduleLongWaitingLowerPriorityByUtility() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1).withSfuCount(24).withStaPerSfu(4);
        SimulationState state = SimulationState.create(config, new Random(24));
        for (Sta sta : state.allStas()) {
            if (sta.priority == PriorityClass.VO || sta.priority == PriorityClass.VI) {
                sta.enqueueForTest(new Packet(sta.priority, 499, sta.priority.packetBits()));
            } else if (sta.priority == PriorityClass.BE) {
                for (int i = 0; i < 8; i++) {
                    sta.enqueueForTest(new Packet(PriorityClass.BE, 0, PriorityClass.BE.packetBits()));
                }
            }
        }

        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(25));
        ScheduleResult result = scheduler.schedule(AlgorithmType.CDRS, state, flatSinr(state, 32.0), 500);

        int beAllocations = 0;
        for (SubblockPlan plan : result.subblockPlans) {
            for (Allocation allocation : plan.allocations) {
                if (allocation.sta.priority == PriorityClass.BE) {
                    beAllocations++;
                }
            }
        }
        assertTrue(beAllocations > 0,
                "CDRS utility should allow long-waiting BE backlog to compete with fresh VO/VI backlog");
    }

    private static void testLowSigmaCdrsKeepsVoViDelayLowWithLinearPriority() {
        SimConfig config = SimConfig.defaults().withSigmaFsDb(2.0).withCycles(400, 40);
        MetricsSnapshot snapshot = new Simulator(config).run(AlgorithmType.CDRS, 1);

        assertTrue(snapshot.voAverageDelayMs <= 5.0, "low-sigma CDRS should keep VO average delay low");
        assertTrue(snapshot.viAverageDelayMs <= 15.0, "low-sigma CDRS should keep VI average delay low");
        assertTrue(snapshot.viP99DelayMs <= snapshot.voP99DelayMs + 2.0 * config.wifiCycleSeconds * 1000.0,
                "linear DARS priority should not strongly suppress VI tail delay");
    }

    private static void testExpectedServedBitsDoesNotExceedCompletablePacketBits() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        SimulationState state = SimulationState.create(config, new Random(26));
        Sta viSta = null;
        for (Sta sta : state.allStas()) {
            if (sta.priority == PriorityClass.VI) {
                viSta = sta;
                break;
            }
        }
        if (viSta == null) {
            throw new AssertionError("expected a VI STA in default topology");
        }
        for (int i = 0; i < 10; i++) {
            viSta.enqueueForTest(new Packet(PriorityClass.VI, 0, PriorityClass.VI.packetBits()));
        }

        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(27));
        ScheduleResult result = scheduler.schedule(AlgorithmType.CDRS, state, flatSinr(state, 60.0), 5);
        Allocation allocation = firstAllocationForSta(result, viSta.id);
        int maxCompletableBits = (int) (allocation.serviceCapacityBits / PriorityClass.VI.packetBits())
                * PriorityClass.VI.packetBits();

        assertTrue(allocation.expectedServedBits <= maxCompletableBits + 1e-6,
                "expectedServedBits should not exceed complete packet bits that can enter PON");
    }

    private static void testWirelessSchedulerUsesActualSinrForTransmission() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        SimulationState state = SimulationState.create(config, new Random(13));
        Sta sta = state.allStas().get(0);
        sta.enqueueForTest(new Packet(sta.priority, 0, sta.priority.packetBits()));
        double[][] reported = flatSinr(state, 40.0);
        double[][] actual = flatSinr(state, 0.0);
        WirelessScheduler scheduler = new WirelessScheduler(config, new Random(14));
        ScheduleResult result = scheduler.schedule(AlgorithmType.CDRS, state, reported, actual, 1);
        assertTrue(result.attempts > 0, "scheduler should attempt the packet using reported SINR");
        assertEquals(result.attempts, result.failures, "actual low SINR should drive transmission failures");
        assertNear(0.0, result.actualSuccessfulBits[sta.sfuIndex][sta.priority.index()], 1e-9,
                "actual arrivals must be based on actual SINR, not reported SINR");
    }

    private static void testMetricAggregationSeparatesOverAndUnderGrant() {
        MetricsCollector metrics = new MetricsCollector(SimConfig.defaults());
        metrics.recordMismatch(100.0, 60.0, true);
        metrics.recordMismatch(50.0, 90.0, true);
        MetricsSnapshot snapshot = metrics.snapshot(AlgorithmType.CDRS, 2.0, 1);
        assertNear(80.0 / 190.0, snapshot.mismatchRatio, 1e-9, "aggregate mismatch");
        assertNear(40.0 / 150.0, snapshot.overGrantRatio, 1e-9, "over grant");
        assertNear(40.0 / 150.0, snapshot.underGrantRatio, 1e-9, "under grant");
    }

    private static void testBenchmarkPregrantUsesTheoreticalScheduledBits() {
        SimConfig config = SimConfig.defaults()
                .withSigmaFsDb(8.0)
                .withCycles(80, 10)
                .withStaPerSfu(16)
                .withTrafficLoadScale(2.0);
        MetricsSnapshot snapshot = new Simulator(config).run(AlgorithmType.BENCHMARK, 1);
        assertTrue(snapshot.overGrantRatio > 0.05,
                "Benchmark pregrant should over-estimate arrivals when theoretical scheduled bits fail wirelessly");
        assertNear(0.0, snapshot.underGrantRatio, 1e-9,
                "theoretical Benchmark pregrant should not under-grant successful Wi-Fi arrivals");
    }

    @SuppressWarnings("unchecked")
    private static void testPonBudgetPrioritizesVoBeforeViWithTenGigabitPool() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        SimulationState state = SimulationState.create(config, new Random(21));
        Sfu sfu0 = state.sfu(0);
        Sfu sfu1 = state.sfu(1);
        for (int i = 0; i < 1562; i++) {
            sfu0.backlog(PriorityClass.VO).add(new Packet(PriorityClass.VO, 1, PriorityClass.VO.packetBits()));
        }
        sfu1.backlog(PriorityClass.VI).add(new Packet(PriorityClass.VI, 1, PriorityClass.VI.packetBits()));

        java.util.ArrayDeque<Packet>[][] arrivals =
                new java.util.ArrayDeque[config.sfuCount][PriorityClass.values().length];
        for (int s = 0; s < config.sfuCount; s++) {
            for (PriorityClass priority : PriorityClass.values()) {
                arrivals[s][priority.index()] = new java.util.ArrayDeque<>();
            }
        }

        double[][] zeroGrant = new double[config.sfuCount][PriorityClass.values().length];
        MetricsCollector metrics = new MetricsCollector(config);
        new OpticalAllocator(config).serve(state, zeroGrant, arrivals, AlgorithmType.BENCHMARK, 2, metrics);

        assertEquals(0, sfu0.backlogBits(PriorityClass.VO),
                "10G PON pool should serve high-priority VO backlog first");
        assertEquals(PriorityClass.VI.packetBits(), sfu1.backlogBits(PriorityClass.VI),
                "VI backlog should wait when VO consumes the 10G cycle budget");
    }

    @SuppressWarnings("unchecked")
    private static void testPonPregrantServesPredictedArrivalsForBothAlgorithms() {
        SimConfig config = SimConfig.defaults().withCycles(10, 1);
        double[][] pregrant = new double[config.sfuCount][PriorityClass.values().length];
        pregrant[0][PriorityClass.VO.index()] = PriorityClass.VO.packetBits();

        SimulationState cdrsState = SimulationState.create(config, new Random(25));
        java.util.ArrayDeque<Packet>[][] cdrsArrivals = newArrivalArrayForTest(config);
        cdrsArrivals[0][PriorityClass.VO.index()].add(
                new Packet(PriorityClass.VO, 1, PriorityClass.VO.packetBits()));
        MetricsCollector cdrsMetrics = new MetricsCollector(config);
        new OpticalAllocator(config).serve(cdrsState, pregrant, cdrsArrivals, AlgorithmType.CDRS, 2, cdrsMetrics);
        assertEquals(0, cdrsState.sfu(0).backlogBits(PriorityClass.VO),
                "DARS DBA should use Wi-Fi prediction to transmit newly arrived VO immediately");
        assertNear(1.0, cdrsMetrics.snapshot(AlgorithmType.CDRS, 0.0, 1).voAverageDelayMs, 1e-9,
                "predicted arrival should be delivered in the current PON cycle");

        SimulationState benchmarkState = SimulationState.create(config, new Random(25));
        java.util.ArrayDeque<Packet>[][] benchmarkArrivals = newArrivalArrayForTest(config);
        benchmarkArrivals[0][PriorityClass.VO.index()].add(
                new Packet(PriorityClass.VO, 1, PriorityClass.VO.packetBits()));
        MetricsCollector benchmarkMetrics = new MetricsCollector(config);
        new OpticalAllocator(config).serve(
                benchmarkState, pregrant, benchmarkArrivals, AlgorithmType.BENCHMARK, 2, benchmarkMetrics);
        assertEquals(0, benchmarkState.sfu(0).backlogBits(PriorityClass.VO),
                "Benchmark DBA should also use its theoretical Wi-Fi schedule as PON pregrant");
        assertNear(1.0, benchmarkMetrics.snapshot(AlgorithmType.BENCHMARK, 0.0, 1).voAverageDelayMs, 1e-9,
                "Benchmark pregrant should deliver successful predicted arrivals in the current PON cycle");
    }

    @SuppressWarnings("unchecked")
    private static void testOpticalGrantCreditCarriesAcrossCycles() {
        SimConfig base = SimConfig.defaults().withCycles(10, 1);
        SimConfig config = base.withPonUpstreamRateBps(
                (PriorityClass.VO.packetBits() / 2.0) / base.wifiCycleSeconds);
        SimulationState state = SimulationState.create(config, new Random(28));
        Sfu sfu = state.sfu(0);
        sfu.backlog(PriorityClass.VO).add(new Packet(PriorityClass.VO, 1, PriorityClass.VO.packetBits()));

        java.util.ArrayDeque<Packet>[][] arrivals =
                new java.util.ArrayDeque[config.sfuCount][PriorityClass.values().length];
        for (int s = 0; s < config.sfuCount; s++) {
            for (PriorityClass priority : PriorityClass.values()) {
                arrivals[s][priority.index()] = new java.util.ArrayDeque<>();
            }
        }

        OpticalAllocator allocator = new OpticalAllocator(config);
        MetricsCollector metrics = new MetricsCollector(config);
        double[][] grant = new double[config.sfuCount][PriorityClass.values().length];
        allocator.serve(state, grant, arrivals, AlgorithmType.BENCHMARK, 2, metrics);
        assertEquals(PriorityClass.VO.packetBits(), sfu.backlogBits(PriorityClass.VO),
                "half-packet PON budget should wait as credit");

        allocator.serve(state, grant, arrivals, AlgorithmType.BENCHMARK, 3, metrics);
        assertEquals(0, sfu.backlogBits(PriorityClass.VO),
                "two half-packet PON budgets should accumulate enough credit to serve one packet");
    }

    @SuppressWarnings("unchecked")
    private static java.util.ArrayDeque<Packet>[][] newArrivalArrayForTest(SimConfig config) {
        java.util.ArrayDeque<Packet>[][] arrivals =
                new java.util.ArrayDeque[config.sfuCount][PriorityClass.values().length];
        for (int s = 0; s < config.sfuCount; s++) {
            for (PriorityClass priority : PriorityClass.values()) {
                arrivals[s][priority.index()] = new java.util.ArrayDeque<>();
            }
        }
        return arrivals;
    }

    private static void testStaConsumeBitsDoesNotPartiallyConsumePackets() {
        Sta sta = new Sta(0, 0, PriorityClass.VI, 30.0);
        sta.enqueueForTest(new Packet(PriorityClass.VI, 0, PriorityClass.VI.packetBits()));

        List<Packet> completed = sta.consumeBits(PriorityClass.VI.packetBits() - 1);

        assertEquals(0, completed.size(), "insufficient budget must not complete a packet");
        assertEquals(PriorityClass.VI.packetBits(), sta.queueBits(),
                "insufficient budget must not partially consume packet bits");
    }

    private static void testLoadMetricsAggregation() {
        MetricsCollector metrics = new MetricsCollector(SimConfig.defaults());
        metrics.recordLoad(36, 16, 10_000.0, true);
        metrics.recordLoad(18, 8, 30_000.0, true);
        MetricsSnapshot snapshot = metrics.snapshot(AlgorithmType.CDRS, 2.0, 1);
        assertNear(0.75, snapshot.usedToneRatio, 1e-9, "used equivalent-bin ratio");
        assertNear(0.1875, snapshot.scheduledStaRatio, 1e-9, "scheduled STA ratio");
        assertNear(20_000.0, snapshot.averageQueueBits, 1e-9, "average queue bits");
    }

    private static void testConfigCanSweepStaCount() {
        SimConfig config = SimConfig.defaults().withStaPerSfu(12);
        assertEquals(12, config.staPerSfu, "STA-per-SFU sweep config");
        MetricsSnapshot snapshot = new Simulator(config.withCycles(2, 1)).run(AlgorithmType.BENCHMARK, 1);
        assertEquals(12, snapshot.staPerSfu, "snapshot carries STA-per-SFU value");
    }

    private static void testFrequencyCliCanIncreaseStaPerSfuWithoutLoadScale() throws Exception {
        Path root = Paths.get("target", "test-output", "frequency-topology-load");
        deleteTree(root);

        Main.main(new String[] {
                "--experiment", "frequency",
                "--cycles", "2",
                "--warmup", "1",
                "--seeds", "1",
                "--sigma", "0",
                "--sfu-count", "10",
                "--sta-per-sfu", "16",
                "--out", root.toString()
        });

        String summary = Files.readString(root.resolve("summary_results.csv"));
        assertTrue(summary.contains("BENCHMARK,0.000,10,16,1,"),
                "frequency CLI should use increased SFU and STA-per-SFU with default load scale");
    }

    private static void testSummaryAggregation() {
        MetricsSnapshot a = new MetricsSnapshot(
                AlgorithmType.CDRS, 4.0, 8, 1,
                0.2, 0.4, 0.5, 0.3, 2.0, 3.0, 0.1,
                1.0, 0.0, 10.0, 9.0, 0.5, 0.4, 100.0);
        MetricsSnapshot b = new MetricsSnapshot(
                AlgorithmType.CDRS, 4.0, 8, 2,
                0.4, 0.2, 0.1, 0.5, 4.0, 5.0, 0.3,
                1.0, 0.0, 12.0, 7.0, 0.7, 0.6, 300.0);
        MetricsSummary summary = MetricsSummary.from(java.util.Arrays.asList(a, b));
        assertEquals(8, summary.staPerSfu, "summary carries STA-per-SFU value");
        assertNear(0.3, summary.retransmissionRatio, 1e-9, "summary retransmission");
        assertNear(0.3, summary.mismatchRatio, 1e-9, "summary mismatch");
        assertNear(3.0, summary.voP99DelayMs, 1e-9, "summary VO p99");
        assertNear(0.6, summary.usedToneRatio, 1e-9, "summary used tone");
        assertNear(200.0, summary.averageQueueBits, 1e-9, "summary queue bits");
        assertTrue(summary.toCsvRow().contains("CDRS,4.000,8"), "summary CSV row");
    }

    private static void testResultsWriterEmitsOnlyCsv() throws IOException {
        Path root = Paths.get("target", "test-output", "csv-only");
        deleteTree(root);

        List<MetricsSnapshot> snapshots = Arrays.asList(
                new MetricsSnapshot(AlgorithmType.BENCHMARK, 4.0, 8, 1,
                        0.2, 0.4, 0.5, 0.3, 2.0, 3.0, 0.0,
                        1.0, 0.0, 10.0, 9.0, 0.5, 0.4, 100.0),
                new MetricsSnapshot(AlgorithmType.CDRS, 4.0, 8, 1,
                        0.1, 0.2, 0.2, 0.1, 1.0, 2.0, 0.7,
                        0.0, 1.0, 11.0, 8.0, 0.6, 0.5, 200.0));

        Path frequencyDir = root.resolve("frequency_selectivity");
        ResultsWriter.writeAll(frequencyDir, snapshots);
        assertTrue(Files.exists(frequencyDir.resolve("per_seed_results.csv")), "raw frequency CSV is written");
        assertTrue(Files.exists(frequencyDir.resolve("summary_results.csv")), "summary frequency CSV is written");
        assertEquals(0L, countFilesWithSuffix(frequencyDir, ".svg"), "frequency writer must not emit SVG");

        Path staDir = root.resolve("sta_count");
        ResultsWriter.writeAllByStaCount(staDir, snapshots);
        assertTrue(Files.exists(staDir.resolve("per_seed_results.csv")), "raw STA-count CSV is written");
        assertTrue(Files.exists(staDir.resolve("summary_results.csv")), "summary STA-count CSV is written");
        assertEquals(0L, countFilesWithSuffix(staDir, ".svg"), "STA-count writer must not emit SVG");
    }

    private static double[][] flatSinr(SimulationState state, double value) {
        double[][] sinr = new double[state.allStas().size()][36];
        for (double[] row : sinr) {
            Arrays.fill(row, value);
        }
        return sinr;
    }

    private static Allocation firstAllocation(ScheduleResult result) {
        for (SubblockPlan plan : result.subblockPlans) {
            if (!plan.allocations.isEmpty()) {
                return plan.allocations.get(0);
            }
        }
        throw new AssertionError("expected at least one allocation");
    }

    private static Allocation firstAllocationForSta(ScheduleResult result, int staId) {
        for (SubblockPlan plan : result.subblockPlans) {
            for (Allocation allocation : plan.allocations) {
                if (allocation.sta.id == staId) {
                    return allocation;
                }
            }
        }
        throw new AssertionError("expected allocation for STA " + staId);
    }

    private static double[] fadingOnly(double[] sinr, double baseSinrDb) {
        double[] fading = new double[sinr.length];
        for (int i = 0; i < sinr.length; i++) {
            fading[i] = sinr[i] - baseSinrDb;
        }
        return fading;
    }

    private static double meanAbsDiff(double[] left, double[] right) {
        double sum = 0.0;
        for (int i = 0; i < left.length; i++) {
            sum += Math.abs(left[i] - right[i]);
        }
        return sum / left.length;
    }

    private static long countFilesWithSuffix(Path root, String suffix) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .count();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            Path[] allPaths = paths.sorted((left, right) -> right.compareTo(left))
                    .toArray(Path[]::new);
            for (Path path : allPaths) {
                Files.delete(path);
            }
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertArrayEquals(int[] expected, int[] actual, String message) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(message + " expected=" + Arrays.toString(expected)
                    + " actual=" + Arrays.toString(actual));
        }
    }

    private static void assertArrayEquals(String[] expected, String[] actual, String message) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(message + " expected=" + Arrays.toString(expected)
                    + " actual=" + Arrays.toString(actual));
        }
    }

    private static void assertNear(double expected, double actual, double tolerance, String message) {
        if (Math.abs(expected - actual) > tolerance) {
            throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
        }
    }
}
