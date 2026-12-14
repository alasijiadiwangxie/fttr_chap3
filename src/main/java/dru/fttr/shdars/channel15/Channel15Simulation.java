package dru.fttr.shdars.channel15;

import dru.fttr.shdars.config.SchemePolicy.PreGrantMode;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.dba.PonMicroframeDba;
import dru.fttr.shdars.entity.*;
import dru.fttr.shdars.mac.AmpduTransceiver;
import dru.fttr.shdars.mac.AmpduTransceiver.ArrivalForecast;
import dru.fttr.shdars.mac.AmpduTransceiver.WirelessCycleBatch;
import dru.fttr.shdars.mac.UlTbPpduTiming;
import dru.fttr.shdars.phy.RuTree80MHz.RuSize;
import dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.*;

import static dru.fttr.shdars.channel15.CalibratedChannel.*;

/** 四份独立无线队列，混合映射的两个光策略读取同一份不可变无线批次。 */
final class Channel15Simulation {
    private static final SubblockModeLayout[] LAYOUTS = {
            SubblockModeLayout.RRU_RRU, SubblockModeLayout.DRU_DRU,
            SubblockModeLayout.RRU_DRU, SubblockModeLayout.DRU_RRU
    };

    enum Scheme {
        BENCHMARK(1, PreGrantMode.PLAN), RRU_AWARE(1, PreGrantMode.PREDICT),
        DRU_AWARE(2, PreGrantMode.PREDICT), HYBRID(15, PreGrantMode.PREDICT),
        HYBRID_PLAN(15, PreGrantMode.PLAN);
        final int layouts;
        final PreGrantMode grant;

        Scheme(int layouts, PreGrantMode grant) {
            this.layouts = layouts;
            this.grant = grant;
        }
    }

    static int[][] capacities(SimulationConfig config) {
        int[][] counts = new int[4][4];
        int symbols = UlTbPpduTiming.availableDataSymbols(config);
        for (AccessCategory ac : AccessCategory.ORDER) {
            for (int k = 0; k < 4; k++) {
                int tones = RuSize.valueOf("RU" + SIZES[k]).dataTones;
                counts[ac.ordinal()][k] = UlTbPpduTiming.packetCapacity(
                        tones, symbols, config.spatialStreams(), 8, config.packetBits(ac));
            }
        }
        return counts;
    }

    private record Optical(Scheme scheme, Mfu queues, PonMicroframeDba dba, MetricsLedger ledger) {}

    private final SimulationConfig config;
    private final int seed;
    private final Sta[][] rooms;
    private final CalibratedChannel channel;
    private final int[][] capacity;
    private final double readyOffset;
    private final ResourceOptimizer optimizer = new ResourceOptimizer();

    Channel15Simulation(SimulationConfig config, int seed, CalibratedChannel channel) {
        this.config = config;
        this.seed = seed;
        this.channel = channel;
        this.rooms = PoissonTraffic.rooms(config);
        this.capacity = capacities(config);
        this.readyOffset = UlTbPpduTiming.ppduDecodeReadyOffsetUs(config);
    }

    private final class Radio {
        final Scheme policy;
        final Mfu queues = new Mfu(rooms);
        final MetricsLedger.Wireless metrics = new MetricsLedger.Wireless(config);
        final List<Optical> outputs = new ArrayList<>(2);
        final int[] backlog = new int[8];
        final int[][] chosen = new int[rooms.length][8];
        final int[][] planned = new int[rooms.length][8];
        final long[] allocations = new long[4];
        final long[] nonemptyByAc = new long[4], missedByAc = new long[4];
        final long[] leavesByAc = new long[4], largeByAc = new long[4];
        final ArrivalForecast[][] forecasts = new ArrivalForecast[rooms.length][4];
        final long[] expected = new long[4];
        final int[] scheduled = new int[4];
        long ties, decisions, strictlyMixed, activeMixed, deltaBits, nonempty, unserved;
        WirelessCycleBatch pending;

        Radio(Scheme scheme) {
            policy = scheme;
            attach(scheme);
            if (scheme == Scheme.HYBRID) attach(Scheme.HYBRID_PLAN);
        }

        void attach(Scheme scheme) {
            outputs.add(new Optical(scheme, new Mfu(rooms), new PonMicroframeDba(config, scheme.grant),
                    new MetricsLedger(config)));
        }

        long queueBits() {
            long total = 0;
            for (Sfu sfu : queues.sfus) for (var q : sfu.staQueues)
                total += (long) q.queue.size() * config.packetBits(q.sta.ac());
            return total;
        }

        void schedule(int cycle, long startUs, State[] states) {
            // 上一批的光侧授权和转发先完成，因此可安全复用 forecasts 数组。
            for (Optical o : outputs) o.dba.serveCycle(startUs, o.queues, pending, o.ledger);
            boolean measure = config.inWindow(startUs);
            for (int s = 0; s < rooms.length; s++) {
                int[][] p = policy == Scheme.BENCHMARK ? BLIND : channel.forecast(states[s].last());
                for (int i = 0; i < 8; i++) backlog[i] = queues.sfus[s].staQueues[i].queue.size();
                optimizer.solve(backlog, capacity, p, policy.layouts, cycle + s);
                Arrays.fill(scheduled, 0);
                Arrays.fill(expected, 0L);
                int occupied = 0;
                for (int i = 0; i < 8; i++) {
                    int col = optimizer.selected[i];
                    chosen[s][i] = col;
                    if (measure && backlog[i] > 0) {
                        nonempty++;
                        nonemptyByAc[i % 4]++;
                        if (col < 0) {
                            unserved++;
                            missedByAc[i % 4]++;
                        }
                    }
                    if (col < 0) continue;
                    int a = i % 4, k = sizeIndex(col);
                    int n = Math.min(backlog[i], capacity[a][k]);
                    int block = col / 60;
                    int bit = (col / 30) % 2;
                    int first = 16 * block + ((col % 30 - OFFSETS[k]) << k);
                    int leaves = ((1 << (1 << k)) - 1) << first;
                    if ((occupied & leaves) != 0 || n <= 0 || bit != LAYOUTS[optimizer.layout].modeAt(block).ordinal())
                        throw new IllegalStateException("illegal or overlapping RU grant");
                    occupied |= leaves;
                    planned[s][i] = n;
                    scheduled[a] += n;
                    expected[a] += (long) p[a][col] * n;
                    if (measure) {
                        allocations[k]++;
                        leavesByAc[a] += 1 << k;
                        if (k == 3) largeByAc[a]++;
                    }
                }
                if (measure && occupied != 0) {
                    metrics.recordLayout(startUs, LAYOUTS[optimizer.layout]);
                    decisions++;
                    if (optimizer.ties > 1) ties++;
                    else if (LAYOUTS[optimizer.layout].isHybrid()) strictlyMixed++;
                    if (LAYOUTS[optimizer.layout].isHybrid() && (occupied & 0xffff) != 0
                            && (occupied >>> 16) != 0) activeMixed++;
                }
                for (int a = 0; a < 4; a++)
                    forecasts[s][a] = new ArrivalForecast(scheduled[a], expected[a] / (double) SCALE);
            }
        }

        void transmit(long startUs, State[] states, List<Packet> arrivals) {
            List<Sfu.DecodedArrival> decoded = new ArrayList<>(arrivals.size() + 32);
            for (int s = 0; s < rooms.length; s++) {
                int actual = states[s].last();
                for (int i = 0; i < 8; i++) {
                    int col = chosen[s][i];
                    if (col < 0) continue;
                    metrics.recordTransmission(startUs, Double.NaN, channel.hitFraction(actual, col));
                    AmpduTransceiver.transmit(config, seed, queues.sfus[s].staQueues[i], planned[s][i],
                            channel.success(actual, i % 4, col), startUs, startUs + readyOffset, metrics, decoded);
                }
            }
            pending = new WirelessCycleBatch(startUs + config.wifiCycleUs(), forecasts, decoded);
            metrics.recordGeneratedPackets(arrivals);
            queues.enqueueGeneratedPackets(arrivals);
        }

        void finish(Map<Scheme,Map<String,Double>> results) {
            for (Optical o : outputs) {
                o.ledger.verifyCohort(metrics, queues, pending, o.queues);
                var row = o.ledger.snapshot(metrics);
                row.put("first_failure_ratio", metrics.firstFailureRatio());
                row.put("queue_delta_bits", (double) deltaBits);
                row.put("nonempty_unserved_ratio", nonempty == 0 ? Double.NaN : (double) unserved / nonempty);
                row.put("layout_tie_share", decisions == 0 ? Double.NaN : (double) ties / decisions);
                row.put("unique_mixed_share", decisions == 0 ? Double.NaN : (double) strictlyMixed / decisions);
                row.put("active_mixed_share", decisions == 0 ? Double.NaN : (double) activeMixed / decisions);
                for (AccessCategory ac : AccessCategory.ORDER) {
                    String prefix = ac.name().toLowerCase(Locale.ROOT);
                    int a = ac.ordinal();
                    row.put(prefix + "_unserved_ratio", nonemptyByAc[a] == 0 ? Double.NaN
                            : (double) missedByAc[a] / nonemptyByAc[a]);
                    row.put(prefix + "_allocations_ru484", (double) largeByAc[a]);
                    row.put(prefix + "_leaf_share", decisions == 0 ? Double.NaN
                            : leavesByAc[a] / (32.0 * decisions));
                }
                for (int i = 0; i < 4; i++) row.put("allocations_ru" + SIZES[i], (double) allocations[i]);
                results.put(o.scheme, row);
            }
        }
    }

    Map<Scheme,Map<String,Double>> run() {
        PoissonTraffic traffic = new PoissonTraffic(config, seed);
        State[] states = new State[rooms.length];
        Arrays.setAll(states, s -> new State(seed, s));
        Radio[] radios = {new Radio(Scheme.BENCHMARK), new Radio(Scheme.RRU_AWARE),
                new Radio(Scheme.DRU_AWARE), new Radio(Scheme.HYBRID)};
        int deadline = Arrays.stream(AccessCategory.ORDER).mapToInt(ac -> ac.deadlineUs).max().orElseThrow();
        int end = config.cycles() + 1 + (deadline - 1) / config.wifiCycleUs();
        for (int cycle = 0; cycle < end; cycle++) {
            long startUs = (long) cycle * config.wifiCycleUs();
            if (cycle == config.warmupCycles()) for (Radio r : radios) r.deltaBits = -r.queueBits();
            if (cycle == config.cycles()) for (Radio r : radios) r.deltaBits += r.queueBits();
            for (Radio r : radios) r.schedule(cycle, startUs, states);
            for (State state : states) state.advance(); // 所有方案锁定本轮调度后才揭晓本轮信道。
            List<Packet> arrivals = traffic.arrive(startUs);
            for (Radio r : radios) r.transmit(startUs, states, arrivals);
        }
        var results = new EnumMap<Scheme,Map<String,Double>>(Scheme.class);
        for (Radio r : radios) r.finish(results);
        return results;
    }
}
