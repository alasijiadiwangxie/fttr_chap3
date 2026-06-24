package dru.fttr.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

public final class WirelessScheduler {
    private final SimConfig config;
    private final Random random;
    private final Map<Integer, List<RruMaskOption>> rruMaskOptionsBySize = new HashMap<>();
    private final Map<Integer, double[]> druMasksBySize = new HashMap<>();

    public WirelessScheduler(SimConfig config, Random random) {
        this.config = config;
        this.random = random;
        initializeMaskCache();
    }

    public ScheduleResult schedule(AlgorithmType algorithm, SimulationState state, double[][] sinrBySta, int cycle) {
        return schedule(algorithm, state, sinrBySta, sinrBySta, cycle);
    }

    public ScheduleResult schedule(
            AlgorithmType algorithm,
            SimulationState state,
            double[][] reportedSinrBySta,
            double[][] actualSinrBySta,
            int cycle) {
        PlanCandidate selected;
        if (algorithm == AlgorithmType.BENCHMARK) {
            selected = buildQueueAwareRruPlan(state, reportedSinrBySta, cycle);
        } else {
            PlanCandidate rru = buildGoodputPlan(ModePair.RRU_ONLY, state, reportedSinrBySta, cycle);
            PlanCandidate dru = buildGoodputPlan(ModePair.DRU_ONLY, state, reportedSinrBySta, cycle);
            selected = dru.score > rru.score * (1.0 + config.modeSwitchMarginRatio) ? dru : rru;
        }
        return execute(selected, actualSinrBySta);
    }

    private PlanCandidate buildQueueAwareRruPlan(SimulationState state, double[][] sinrBySta, int cycle) {
        List<SubblockPlan> plans = new ArrayList<>();
        Set<Integer> scheduledStaIds = new HashSet<>();
        double totalScore = 0.0;
        List<Sta> orderedStas = new ArrayList<>(state.allStas());
        int staCount = Math.max(1, orderedStas.size());
        int pollStart = Math.floorMod(cycle, staCount);
        orderedStas.sort(Comparator
                .comparingDouble((Sta sta) -> -benchmarkScore(sta))
                .thenComparingInt(sta -> pollDistance(sta.id, pollStart, staCount)));

        for (int subblock = 0; subblock < config.subblockCount; subblock++) {
            SubblockPlan plan = new SubblockPlan(subblock, ResourceMode.RRU);
            for (Sta sta : orderedStas) {
                if (scheduledStaIds.contains(sta.id) || !sta.hasTraffic()) {
                    continue;
                }
                Allocation allocation = queueAwareRruAllocation(sta, subblock, plan, sinrBySta, cycle);
                if (allocation == null) {
                    continue;
                }
                plan.add(allocation);
                scheduledStaIds.add(sta.id);
                totalScore += allocation.score;
                if (plan.usedTones >= config.totalTones80) {
                    break;
                }
            }
            plans.add(plan);
        }
        return new PlanCandidate(ModePair.RRU_ONLY, plans, totalScore);
    }

    private static double benchmarkScore(Sta sta) {
        double queuedPackets = sta.queueBits() / (double) Math.max(1, sta.priority.packetBits());
        return sta.priority.weight * Math.log1p(queuedPackets);
    }

    private static int pollDistance(int staId, int pollStart, int staCount) {
        return Math.floorMod(staId - pollStart, staCount);
    }

    private Allocation queueAwareRruAllocation(
            Sta sta,
            int subblock,
            SubblockPlan plan,
            double[][] sinrBySta,
            int cycle) {
        int selectedSize = -1;
        RruMaskOption selectedOption = null;
        int largestFittingSize = -1;
        RruMaskOption largestFittingOption = null;
        double queueBits = sta.queueBits();
        for (int ruSize : ResourceRules.RRU_SIZES) {
            int bins = (int) ResourceMask.equivBins(ruSize);
            if (plan.usedTones + bins > config.totalTones80) {
                continue;
            }
            RruMaskOption option = firstAvailableRruOption(plan, ruSize);
            if (option == null) {
                continue;
            }
            largestFittingSize = ruSize;
            largestFittingOption = option;
            double capacity = LinkModel.actualCapacityBits(ResourceMode.RRU, LinkModel.theoreticalBits(ruSize, config), config);
            if (capacity >= queueBits) {
                selectedSize = ruSize;
                selectedOption = option;
                break;
            }
        }
        if (selectedOption == null) {
            selectedSize = largestFittingSize;
            selectedOption = largestFittingOption;
        }
        if (selectedOption == null) {
            return null;
        }
        double[] subSinr = subblockSinr(sinrBySta[sta.id], subblock);
        return candidateAllocation(sta, subblock, ResourceMode.RRU, selectedSize, subSinr,
                selectedOption.startBin, selectedOption.mask, false, cycle);
    }

    private RruMaskOption firstAvailableRruOption(SubblockPlan plan, int ruSize) {
        for (RruMaskOption option : rruMaskOptionsBySize.get(ruSize)) {
            if (plan.canPlaceRruMask(option.mask)) {
                return option;
            }
        }
        return null;
    }

    private PlanCandidate buildGoodputPlan(ModePair pair, SimulationState state, double[][] sinrBySta, int cycle) {
        List<SubblockPlan> plans = new ArrayList<>();
        Set<Integer> scheduledStaIds = new HashSet<>();
        double totalScore = 0.0;

        for (int subblock = 0; subblock < config.subblockCount; subblock++) {
            ResourceMode mode = pair.modeAt(subblock);
            SubblockPlan plan = new SubblockPlan(subblock, mode);
            while (plan.usedTones < config.totalTones80) {
                Allocation best = null;
                for (Sta sta : state.allStas()) {
                    if (scheduledStaIds.contains(sta.id) || !sta.hasTraffic()) {
                        continue;
                    }
                    double[] subSinr = subblockSinr(sinrBySta[sta.id], subblock);
                    for (int ruSize : ResourceRules.allowedRuSizes(pair, mode, subblock)) {
                        int bins = (int) ResourceMask.equivBins(ruSize);
                        if (plan.usedTones + bins > config.totalTones80) {
                            continue;
                        }
                        if (mode == ResourceMode.RRU) {
                            for (RruMaskOption option : rruMaskOptionsBySize.get(ruSize)) {
                                if (!plan.canPlaceRruMask(option.mask)) {
                                    continue;
                                }
                                Allocation candidate = candidateAllocation(
                                        sta, subblock, mode, ruSize, subSinr, option.startBin, option.mask, true, cycle);
                                if (candidate != null && isBetterAllocation(candidate, best)) {
                                    best = candidate;
                                }
                            }
                        } else {
                            double[] mask = druMasksBySize.get(ruSize);
                            Allocation candidate = candidateAllocation(
                                    sta, subblock, mode, ruSize, subSinr, Double.NaN, mask, true, cycle);
                            if (candidate != null && isBetterAllocation(candidate, best)) {
                                best = candidate;
                            }
                        }
                    }
                }
                if (best == null) {
                    break;
                }
                plan.add(best);
                scheduledStaIds.add(best.sta.id);
                totalScore += best.score;
            }
            plans.add(plan);
        }
        return new PlanCandidate(pair, plans, totalScore);
    }

    private boolean isBetterAllocation(Allocation candidate, Allocation currentBest) {
        if (currentBest == null) {
            return true;
        }
        double epsilon = 1e-9 * Math.max(1.0, Math.abs(currentBest.score));
        if (candidate.score > currentBest.score + epsilon) {
            return true;
        }
        return Math.abs(candidate.score - currentBest.score) <= epsilon && candidate.ruSize < currentBest.ruSize;
    }

    private Allocation candidateAllocation(
            Sta sta,
            int subblock,
            ResourceMode mode,
            int ruSize,
            double[] subSinr,
            double startBin,
            double[] mask,
            boolean linkAwarePrediction,
            int cycle) {
        double queueBits = sta.queueBits();
        double rawBits = LinkModel.theoreticalBits(ruSize, config);
        double continuousCapacity = Math.min(queueBits, LinkModel.actualCapacityBits(mode, rawBits, config));
        double serviceCapacity = sta.completableBits(continuousCapacity);
        if (serviceCapacity <= 0.0) {
            return null;
        }
        double effSinr = LinkModel.effectiveSinr(mode, ruSize, subSinr, mask, config);
        double predictedSinr = linkAwarePrediction
                ? LinkModel.predictedReliabilitySinr(mode, effSinr, config)
                : effSinr;
        double pSucc = LinkModel.successProbability(predictedSinr, config);
        double predictedPSucc = linkAwarePrediction ? pSucc : 1.0;
        double expected = serviceCapacity * predictedPSucc;
        double std = MathUtil.weightedStd(subSinr, mask);
        double risk = ReliabilityRisk.compute(sta.perEstimate(), std, sta.baseSinrDb, config);
        double score = linkAwarePrediction
                ? cdrsScore(sta, expected, predictedPSucc, risk, ruSize, cycle)
                : benchmarkScore(sta) * expected;
        return new Allocation(sta, subblock, mode, ruSize, startBin, mask, pSucc, serviceCapacity, expected, score);
    }

    private double cdrsScore(Sta sta, double expected, double predictedPSucc, double risk, int ruSize, int cycle) {
        double holDelayMs = sta.headOfLineDelayCycles(cycle) * config.wifiCycleSeconds * 1000.0;
        double delayTargetMs = sta.priority == PriorityClass.VO ? 4.0
                : sta.priority == PriorityClass.VI ? 8.0 : 80.0;
        double urgency = 1.0 + holDelayMs / delayTargetMs;
        double priorityFactor = sta.priority.weight * sta.priority.weight;
        double expectedPerBin = expected / Math.max(1.0, ResourceMask.equivBins(ruSize));
        return priorityFactor * expectedPerBin * Math.max(0.05, predictedPSucc)
                * urgency * (1.0 + config.riskWeight * risk);
    }

    private void initializeMaskCache() {
        for (int ruSize : ResourceRules.RRU_SIZES) {
            List<RruMaskOption> options = new ArrayList<>();
            for (int startBin = 0; startBin < config.binsPerSubblock; startBin++) {
                if (ResourceMask.canPlaceRru(startBin, ruSize, config.binsPerSubblock)) {
                    options.add(new RruMaskOption(
                            startBin, ResourceMask.rruMaskAt(startBin, ruSize, config.binsPerSubblock)));
                }
            }
            rruMaskOptionsBySize.put(ruSize, options);
        }
        for (int ruSize : ResourceRules.DRU_SIZES) {
            druMasksBySize.put(ruSize, ResourceMask.druMask(ruSize));
        }
    }

    private double[] subblockSinr(double[] fullSinr, int subblock) {
        double[] subSinr = new double[config.binsPerSubblock];
        System.arraycopy(fullSinr, subblock * config.binsPerSubblock, subSinr, 0, config.binsPerSubblock);
        return subSinr;
    }

    private ScheduleResult execute(PlanCandidate best, double[][] actualSinrBySta) {
        ScheduleResult result = new ScheduleResult(best.pair, config.sfuCount);
        result.subblockPlans.addAll(best.plans);
        for (SubblockPlan plan : best.plans) {
            for (Allocation allocation : plan.allocations) {
                result.recordExpectedAllocation(allocation);
                double actualPsucc = actualSuccessProbability(allocation, actualSinrBySta[allocation.sta.id]);
                boolean success = random.nextDouble() < actualPsucc;
                allocation.sta.recordAttempt(success);
                double actualBits = 0.0;
                List<Packet> deliveredPackets = java.util.Collections.emptyList();
                if (success) {
                    deliveredPackets = allocation.sta.consumeBits(allocation.serviceCapacityBits);
                    actualBits = deliveredBits(deliveredPackets);
                }
                result.recordTransmission(allocation, success, actualBits, deliveredPackets);
            }
        }
        return result;
    }

    private static double deliveredBits(List<Packet> packets) {
        double bits = 0.0;
        for (Packet packet : packets) {
            bits += packet.sizeBits;
        }
        return bits;
    }

    private double actualSuccessProbability(Allocation allocation, double[] fullActualSinr) {
        double[] subSinr = new double[config.binsPerSubblock];
        System.arraycopy(fullActualSinr, allocation.subblockIndex * config.binsPerSubblock,
                subSinr, 0, config.binsPerSubblock);
        double effSinr = LinkModel.effectiveSinr(allocation.mode, allocation.ruSize, subSinr, allocation.mask, config);
        return LinkModel.successProbability(
                LinkModel.actualReliabilitySinr(allocation.mode, effSinr, config),
                config);
    }

    private static final class PlanCandidate {
        final ModePair pair;
        final List<SubblockPlan> plans;
        final double score;

        PlanCandidate(ModePair pair, List<SubblockPlan> plans, double score) {
            this.pair = pair;
            this.plans = plans;
            this.score = score;
        }
    }

    private static final class RruMaskOption {
        final double startBin;
        final double[] mask;

        RruMaskOption(double startBin, double[] mask) {
            this.startBin = startBin;
            this.mask = mask;
        }
    }
}
