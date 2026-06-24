package dru.fttr.sim;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class MetricsCollector {
    private final SimConfig config;
    private int attempts;
    private int failures;
    private double mismatchNumerator;
    private double mismatchDenominator;
    private double overGrantNumerator;
    private double overGrantDenominator;
    private double underGrantNumerator;
    private double underGrantDenominator;
    private int totalAllocations;
    private int druAllocations;
    private int loadSamples;
    private double usedToneRatioSum;
    private double scheduledStaRatioSum;
    private double queueBitsSum;
    private final Map<ModePair, Integer> modeCounts = new EnumMap<>(ModePair.class);
    private final List<Double>[] delaysMs;
    private final double[] deliveredBitsByPriority = new double[PriorityClass.values().length];
    private final double[] wirelessSuccessfulBitsByPriority = new double[PriorityClass.values().length];

    @SuppressWarnings("unchecked")
    public MetricsCollector(SimConfig config) {
        this.config = config;
        this.delaysMs = new List[PriorityClass.values().length];
        for (int i = 0; i < delaysMs.length; i++) {
            delaysMs[i] = new ArrayList<>();
        }
        for (ModePair pair : ModePair.values()) {
            modeCounts.put(pair, 0);
        }
    }

    public void recordWireless(ScheduleResult result, boolean include) {
        if (!include) {
            return;
        }
        attempts += result.attempts;
        failures += result.failures;
        totalAllocations += result.totalAllocations;
        druAllocations += result.druAllocations;
        modeCounts.merge(result.modePair, 1, Integer::sum);
        for (int s = 0; s < result.actualSuccessfulBits.length; s++) {
            for (PriorityClass priority : PriorityClass.values()) {
                wirelessSuccessfulBitsByPriority[priority.index()] += result.actualSuccessfulBits[s][priority.index()];
            }
        }
    }

    public void recordMismatch(double pregrant, double actual, boolean include) {
        if (!include) {
            return;
        }
        mismatchNumerator += Math.abs(pregrant - actual);
        mismatchDenominator += Math.max(Math.max(pregrant, actual), 1.0);
        overGrantNumerator += Math.max(pregrant - actual, 0.0);
        overGrantDenominator += pregrant;
        underGrantNumerator += Math.max(actual - pregrant, 0.0);
        underGrantDenominator += actual;
    }

    public void recordLoad(int usedTones, int scheduledStaCount, double queueBits, boolean include) {
        if (!include) {
            return;
        }
        loadSamples++;
        usedToneRatioSum += (double) usedTones / (config.totalTones80 * config.subblockCount);
        scheduledStaRatioSum += (double) scheduledStaCount / (config.sfuCount * config.staPerSfu);
        queueBitsSum += queueBits;
    }

    public void recordDelivered(Packet packet, int receiveCycle) {
        if (packet.generationCycle < config.warmupCycles) {
            return;
        }
        double delayMs = (receiveCycle - packet.generationCycle) * config.wifiCycleSeconds * 1000.0;
        delaysMs[packet.priority.index()].add(delayMs);
        deliveredBitsByPriority[packet.priority.index()] += packet.sizeBits;
    }

    public MetricsSnapshot snapshot(AlgorithmType algorithm, double sigmaFsDb, int seed) {
        double measuredSeconds = Math.max(1, config.cycles - config.warmupCycles) * config.wifiCycleSeconds;
        double voThroughput = wirelessThroughputMbps(PriorityClass.VO, measuredSeconds);
        double viThroughput = wirelessThroughputMbps(PriorityClass.VI, measuredSeconds);
        double beThroughput = wirelessThroughputMbps(PriorityClass.BE, measuredSeconds);
        double bkThroughput = wirelessThroughputMbps(PriorityClass.BK, measuredSeconds);
        return new MetricsSnapshot(
                algorithm,
                sigmaFsDb,
                config.sfuCount,
                config.staPerSfu,
                seed,
                attempts == 0 ? 0.0 : (double) failures / attempts,
                mismatchDenominator == 0.0 ? 0.0 : mismatchNumerator / mismatchDenominator,
                overGrantDenominator == 0.0 ? 0.0 : overGrantNumerator / overGrantDenominator,
                underGrantDenominator == 0.0 ? 0.0 : underGrantNumerator / underGrantDenominator,
                percentile(delaysMs[PriorityClass.VO.index()], 0.99),
                percentile(delaysMs[PriorityClass.VI.index()], 0.99),
                percentile(delaysMs[PriorityClass.BE.index()], 0.99),
                percentile(delaysMs[PriorityClass.BK.index()], 0.99),
                average(delaysMs[PriorityClass.VO.index()]),
                average(delaysMs[PriorityClass.VI.index()]),
                average(delaysMs[PriorityClass.BE.index()]),
                average(delaysMs[PriorityClass.BK.index()]),
                jitter(delaysMs[PriorityClass.VO.index()]),
                jitter(delaysMs[PriorityClass.VI.index()]),
                jitter(delaysMs[PriorityClass.BE.index()]),
                jitter(delaysMs[PriorityClass.BK.index()]),
                totalAllocations == 0 ? 0.0 : (double) druAllocations / totalAllocations,
                modeRatio(ModePair.RRU_ONLY),
                modeRatio(ModePair.DRU_ONLY),
                voThroughput + viThroughput + beThroughput + bkThroughput,
                voThroughput,
                viThroughput,
                beThroughput,
                bkThroughput,
                loadSamples == 0 ? 0.0 : usedToneRatioSum / loadSamples,
                loadSamples == 0 ? 0.0 : scheduledStaRatioSum / loadSamples,
                loadSamples == 0 ? 0.0 : queueBitsSum / loadSamples);
    }

    private double wirelessThroughputMbps(PriorityClass priority, double measuredSeconds) {
        return wirelessSuccessfulBitsByPriority[priority.index()] / measuredSeconds / 1e6;
    }

    private double modeRatio(ModePair pair) {
        int total = 0;
        for (int count : modeCounts.values()) {
            total += count;
        }
        return total == 0 ? 0.0 : (double) modeCounts.get(pair) / total;
    }

    private static double percentile(List<Double> values, double percentile) {
        if (values.isEmpty()) {
            return 0.0;
        }
        List<Double> copy = new ArrayList<>(values);
        Collections.sort(copy);
        int index = (int) Math.ceil(percentile * copy.size()) - 1;
        index = Math.max(0, Math.min(index, copy.size() - 1));
        return copy.get(index);
    }

    private static double average(List<Double> values) {
        if (values.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (double value : values) {
            sum += value;
        }
        return sum / values.size();
    }

    private static double jitter(List<Double> values) {
        if (values.isEmpty()) {
            return 0.0;
        }
        double mean = average(values);
        double sumSquares = 0.0;
        for (double value : values) {
            double diff = value - mean;
            sumSquares += diff * diff;
        }
        return Math.sqrt(sumSquares / values.size());
    }
}
