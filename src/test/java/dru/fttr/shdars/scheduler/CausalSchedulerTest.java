package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.channel.ChannelReport;
import dru.fttr.shdars.channel.ChannelTruth;
import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.channel.ObssInterference;
import dru.fttr.shdars.config.SchemePolicy.Radio;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuForecast;
import dru.fttr.shdars.phy.RuTree80MHz.RuMode;

import java.util.HashSet;
import java.util.List;
import java.util.Properties;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

/** 在同一个队列快照比较候选集。动态轨迹分叉后不能断言逐轮目标仍支配。 */
public final class CausalSchedulerTest {
    private CausalSchedulerTest() {}

    public static void runAll() {
        for (int blocks : List.of(1, 2)) {
            var props = new Properties();
            props.setProperty("phy.subblockCount", Integer.toString(blocks));
            var cfg = SimulationConfig.defaults().withOverrides(props).withTopology(1, 8, .5)
                    .withSigmaFsDb(4).withFixedInterference(1, 8);
            var rooms = IndoorTopology.createRooms(cfg, 13);
            Sfu sfu = new Sfu(0, rooms[0]);
            var model = new EesmSinrModel(cfg, rooms);
            var scheduler = new ShDarsScheduler(cfg, model);
            var truth = new ChannelTruth(cfg, 7);
            var obss = new ObssInterference(cfg, 7);
            var report = new ChannelReport(cfg, 7);
            var forecast = new RuForecast(cfg, rooms, model);
            check(scheduler.scheduleSfu(Radio.HYBRID, sfu, 0, forecast).assignments().isEmpty(), "no traffic");
            var only = sfu.staQueues[0];
            only.enqueue(new Packet(0,0,0,only.sta.ac(),0));
            int[] occupancy = new int[blocks*4];
            for (int t = 0; t < 8192; t++) {
                var a = scheduler.scheduleSfu(Radio.BLIND, sfu, t, forecast).assignments().get(0);
                int i = dru.fttr.shdars.phy.RuTree80MHz.of(RuMode.RRU).slots242.indexOf(a.node());
                occupancy[4*a.subblock()+i]++;
            }
            for (int n : occupancy) near(1.0/occupancy.length, n/8192.0, .02, "balanced blind physical slots");
            only.queue.clear();
            for (var qs : sfu.staQueues)
                qs.enqueue(new Packet(qs.sta.id(), qs.sta.id(), 0, qs.sta.ac(), 0));
            for (int t=0; t<24; t++) {
                report.observePrevious(t, truth, obss);
                forecast.update(t, report);
                var before = scheduler.scheduleSfu(Radio.HYBRID, sfu, t, forecast);
                truth.advanceToCycle(t);
                obss.advanceToCycle(t);
                check(before.equals(scheduler.scheduleSfu(Radio.HYBRID, sfu, t, forecast)),
                        "current fading cannot change a frozen choice");
                var r = scheduler.scheduleSfu(Radio.AWARE, sfu, t, forecast);
                var u = scheduler.scheduleSfu(Radio.UNIFORM, sfu, t, forecast);
                check(!r.modeLayout().usesDru() && !u.modeLayout().isHybrid(), "restricted layouts");
                check(r.totalScore() <= u.totalScore() + 1e-7 && u.totalScore() <= before.totalScore() + 1e-7,
                        "nested scores on same state");
                if (blocks == 1) check(before.equals(u), "80 MHz has no hybrid choice");
                for (var choice : List.of(r,u,before)) {
                    var used = new HashSet<Integer>();
                    var slots = new HashSet<Integer>();
                    double sum = 0;
                    for (var a : choice.assignments()) {
                        var sta = sfu.stations[a.localStaIndex()];
                        var mode = choice.modeLayout().modeAt(a.subblock());
                        int k = dru.fttr.shdars.phy.RuTree80MHz.of(mode).slots242.indexOf(a.node());
                        int index = 4*a.subblock()+k;
                        check(used.add(sta.id()) && k >= 0 && slots.add(index), "one STA, one RU");
                        check(a.link().mcs() == model.mcs(sta), "common MCS");
                        sum += (4-sta.ac().ordinal()) * sta.ac().bits * forecast.success(mode, sta, index);
                    }
                    near(sum, choice.totalScore(), 1e-7, "sum of selected weights");
                    check(used.size() == blocks*4, "no slot lost");
                }
            }
        }
        // 独立命中：用实际解码函数枚举全部等概率掩码，不能使用当期命中位置。
        var cfg = SimulationConfig.defaults().withTopology(1, 4, .5).withInterference(.5, 8);
        var rooms = IndoorTopology.createRooms(cfg, 4);
        var model = new EesmSinrModel(cfg, rooms);
        var forecast = new RuForecast(cfg, rooms, model);
        forecast.update(0, new ChannelReport(cfg, 3));
        double[] flat = new ChannelTruth(cfg, 4).actualLinearGain()[0];
        for (var sta : rooms[0]) for (var mode : RuMode.values()) for (int i=0; i<4; i++) {
            var node = dru.fttr.shdars.phy.RuTree80MHz.of(mode).slots242.get(i);
            double expected = 0;
            for (int mask=0; mask<16; mask++)
                expected += model.actualMpduSuccessProbability(sta, node, 0, flat,
                        new ObssInterference(cfg.withFixedInterference(mask, 8), 3)) / 16;
            near(expected, forecast.success(mode, sta, i), 1e-12, "mask expectation");
        }
    }
}
