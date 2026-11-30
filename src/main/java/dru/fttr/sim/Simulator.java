package dru.fttr.sim;

import java.util.ArrayDeque;
import java.util.Random;

public final class Simulator {
    private final SimConfig config;

    public Simulator(SimConfig config) {
        this.config = config;
    }

    @SuppressWarnings("unchecked")
    public MetricsSnapshot run(AlgorithmType algorithm, int seed) {
        Random topologyRandom = new Random(seed * 31L + 1);
        Random trafficRandom = new Random(seed * 31L + 2);
        Random channelRandom = new Random(seed * 31L + 3);
        Random scheduleRandom = new Random(seed * 31L + 4);
        SimulationState state = SimulationState.create(config, topologyRandom);
        ChannelModel channelModel = new ChannelModel(channelRandom, config);
        WirelessScheduler scheduler = new WirelessScheduler(config, scheduleRandom);
        OpticalAllocator opticalAllocator = new OpticalAllocator(config);
        MetricsCollector metrics = new MetricsCollector(config);
        CycleBookkeeper bookkeeper = new CycleBookkeeper(config.sfuCount, PriorityClass.values().length);
        ArrayDeque<Packet>[][] pendingPackets = newArrivalArray();

        for (int cycle = 0; cycle < config.cycles; cycle++) {
            CycleBookkeeper.CycleData cycleData = bookkeeper.advanceToCycle(cycle);
            boolean includeCycle = cycle >= config.warmupCycles;
            for (int s = 0; s < config.sfuCount; s++) {
                for (PriorityClass priority : PriorityClass.values()) {
                    int p = priority.index();
                    metrics.recordMismatch(
                            cycleData.pregrantNewBits[s][p],
                            cycleData.actualNewArrivalBits[s][p],
                            includeCycle);
                }
            }
            opticalAllocator.serve(state, cycleData.pregrantNewBits, pendingPackets, algorithm, cycle, metrics);
            pendingPackets = newArrivalArray();

            TrafficGenerator.generateForCycle(state, config, trafficRandom, cycle);
            ChannelModel.CycleSinr channel = channelModel.generateCycle(state);
            ScheduleResult scheduleResult = scheduler.schedule(
                    algorithm, state, channel.reportedSinrBySta, channel.actualSinrBySta, cycle);
            metrics.recordWireless(scheduleResult, includeCycle);
            metrics.recordLoad(
                    scheduleResult.usedTones(),
                    scheduleResult.totalAllocations,
                    state.totalQueueBits(),
                    includeCycle);
            for (int s = 0; s < config.sfuCount; s++) {
                for (PriorityClass priority : PriorityClass.values()) {
                    int p = priority.index();
                    bookkeeper.recordWirelessSchedule(
                            cycle,
                            s,
                            priority,
                            scheduleResult.expectedServedBits[s][p],
                            scheduleResult.actualSuccessfulBits[s][p]);
                    pendingPackets[s][p].addAll(scheduleResult.successfulPackets[s][p]);
                }
            }
        }

        return metrics.snapshot(algorithm, config.sigmaFsDb, seed);
    }

    @SuppressWarnings("unchecked")
    private ArrayDeque<Packet>[][] newArrivalArray() {
        ArrayDeque<Packet>[][] result = new ArrayDeque[config.sfuCount][PriorityClass.values().length];
        for (int s = 0; s < config.sfuCount; s++) {
            for (PriorityClass priority : PriorityClass.values()) {
                result[s][priority.index()] = new ArrayDeque<>();
            }
        }
        return result;
    }
}
