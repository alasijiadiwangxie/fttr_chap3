package dru.fttr.shdars.mac;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.entity.Sta;
import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;

public final class RetryAccountingTest {
    private RetryAccountingTest() {}

    public static void runAll() {
        var t = new Trial(4, 1);
        t.send(0, 1);
        t.send(2, 0);
        check(t.ids().equals(List.of(0L,1L,2L,3L)), "FIFO retained");
        t.send(2, 1);
        check(t.ids().equals(List.of(2L,3L)) && t.rx.size() == 2, "only scheduled packets retried");
        near(3907.2, t.rx.get(0).readyUs(), 1e-9, "timestamp of final attempt");
        t.send(2, 1);
        check(t.ids().isEmpty() && t.rx.size() == 4, "all received");
        near(2.0/6, t.metric("wireless_retrans_ratio"), 1e-12, "retry attempts per all attempts");
        near(0, t.metric("retry_drop_ratio"), 0, "nothing dropped");

        for (int limit : new int[]{0,1,6}) {
            var lost = new Trial(3, limit);
            for (int i = 0; i <= limit; i++) {
                check(lost.ids().size() == 3, "drop only after exhausting retries");
                lost.send(3, 0);
            }
            check(lost.rx.isEmpty() && lost.ids().isEmpty(), "terminal failure");
            near(3 * (limit + 1), lost.metric("wireless_attempts"), 0, "first attempt plus retries");
            near(3 * limit, lost.metric("wireless_retries"), 0, "retries");
            near(1, lost.metric("retry_drop_ratio"), 0, "all dropped");
        }

        var mixed = new Trial(12, 2);
        mixed.send(10, .5);
        check(!mixed.rx.isEmpty() && mixed.rx.size() < 10, "partial delivery");
        var expected = new ArrayList<Long>();
        for (long id = 0; id < 12; id++) expected.add(id);
        for (var p : mixed.rx) check(expected.remove(Long.valueOf(p.packet().id())), "delivered once");
        check(mixed.ids().equals(expected), "failed and unsent packets retain order");
        mixed.send(expected.size(), 1);
        check(mixed.rx.size() == 12 && mixed.ids().isEmpty(), "partial replay");
        var random = new Trial(40_000, 2);
        for (int i = 0; i < 1000; i++) random.send(40, .75);
        near(.75, random.rx.size()/40_000.0, .012, "independent attempt draws");
    }

    private static final class Trial {
        final Sta.QueueState q;
        final MetricsLedger.Wireless counter;
        final MetricsLedger ledger;
        final AmpduTransceiver mac;
        final List<Sfu.DecodedArrival> rx = new ArrayList<>();
        int cycle = 1;

        Trial(int size, int retries) {
            Properties p = new Properties();
            p.setProperty("mac.maxRetries", Integer.toString(retries));
            var cfg = SimulationConfig.defaults().withTopology(1,1,0).withHorizon(1100,0).withOverrides(p);
            var rooms = new Sta[][]{{new Sta(0,0,0,AccessCategory.VO,2,65,false)}};
            mac = new AmpduTransceiver(cfg, new EesmSinrModel(cfg, rooms), 91);
            counter = new MetricsLedger.Wireless(cfg);
            ledger = new MetricsLedger(cfg);
            q = new Mfu(rooms).sfus[0].staQueues[0];
            for (int i=0; i<size; i++) {
                Packet packet = new Packet(i,0,0,AccessCategory.VO,0);
                q.enqueue(packet);
                counter.recordGeneratedPackets(List.of(packet));
            }
        }

        void send(int count, double p) {
            long start = 1000L * cycle++;
            mac.transmit(q, count, p, start, start+907.2, counter, rx);
        }

        List<Long> ids() { return q.queue.stream().map(m -> m.packet.id()).toList(); }
        double metric(String name) { return ledger.snapshot(counter).get(name); }
    }
}
