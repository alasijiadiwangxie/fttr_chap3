package dru.fttr.shdars.dba;

import dru.fttr.shdars.channel.IndoorTopology;
import dru.fttr.shdars.config.SchemePolicy;
import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.entity.AccessCategory;
import dru.fttr.shdars.entity.Mfu;
import dru.fttr.shdars.entity.Packet;
import dru.fttr.shdars.entity.Sfu;
import dru.fttr.shdars.mac.AmpduTransceiver;
import dru.fttr.shdars.simulator.MetricsLedger;

import java.util.Arrays;
import java.util.List;

import static dru.fttr.shdars.TestSupport.check;

public final class PonMicroframeDbaTest {
    private PonMicroframeDbaTest() {}

    public static void runAll() {
        verifyPreGrantRoundingModes();
        verifyExclusiveSlotWasteSpillAndPriority();
    }

    private static void verifyPreGrantRoundingModes() {
        // Fixes Bug #6: Unbiased mean does NOT ceil 0.35 expected VO packets to 1 full packet
        check(SchemePolicy.PreGrantMode.RAW_SCHEDULED.requestPackets(AccessCategory.VO, 2, 0.35, 0.20, 1.0) == 2,
                "RAW_SCHEDULED requests full scheduled packets");
        check(SchemePolicy.PreGrantMode.UNBIASED_MEAN.requestPackets(AccessCategory.VO, 1, 0.35, 0.22, 1.0) == 0,
                "UNBIASED_MEAN rounds 0.35 to 0 instead of inflating to 1");
        check(SchemePolicy.PreGrantMode.UNBIASED_MEAN.requestPackets(AccessCategory.VO, 1, 0.65, 0.22, 1.0) == 1,
                "UNBIASED_MEAN rounds 0.65 to 1");
        check(SchemePolicy.PreGrantMode.RISK_QUANTILE.requestPackets(AccessCategory.VO, 1, 0.35, 0.25, 1.0) == 1,
                "RISK_QUANTILE adds kappa*std (0.35 + 1.28*0.5 = 0.99 -> 1) for high-priority VO protection");
        check(SchemePolicy.PreGrantMode.RISK_QUANTILE.requestPackets(AccessCategory.BE, 4, 2.30, 0.90, 1.0) == 2,
                "RISK_QUANTILE uses unbiased rounding for BE where kappa = 0");
    }

    private static void verifyExclusiveSlotWasteSpillAndPriority() {
        SimulationConfig cfg = SimulationConfig.defaults()
                .withTopology(2, 4, 0.0)
                .withPonAndLoad(0.04, 0.5);
        Mfu mfu = new Mfu(IndoorTopology.createRooms(cfg, 1));
        PonMicroframeDba dba = new PonMicroframeDba(cfg, SchemePolicy.B4_HYBRID_MEAN);
        MetricsLedger metrics = new MetricsLedger(cfg);

        AmpduTransceiver.ArrivalForecast[][] fc = emptyForecasts(2);
        fc[0][AccessCategory.VO.ordinal()] = new AmpduTransceiver.ArrivalForecast(1, 0.9, 0.09);
        fc[1][AccessCategory.VO.ordinal()] = new AmpduTransceiver.ArrivalForecast(2, 1.8, 0.20);

        // At frameStart = 2000, SFU 0 requests 1 VO slot, SFU 1 requests 2 VO slots (frame capacity = 5000 bits, VO = 2048 bits)
        // Rotation = (0 + 2) % 2 = 0 -> SFU 0 gets 1 slot, SFU 1 gets 1 slot (1 clipped). Suppose SFU 0 decoded 0 packets!
        Packet pSfu1 = new Packet(10L, 4, 1, AccessCategory.VO, 1100);
        PonMicroframeDba.FrameOutcome out = dba.stepMicroframe(
                2000L,
                mfu,
                new AmpduTransceiver.WirelessCycleBatch(
                        2000L, fc, List.of(new Sfu.DecodedArrival(pSfu1, 1908.0))),
                metrics);
        check(out.payloadBits() == AccessCategory.VO.bits, "SFU 1 sends 1 VO packet");
        check(out.idleWasteBits() == AccessCategory.VO.bits, "SFU 0 empty reserved TDMA slot becomes idle waste");
        check(out.clippedBits() == AccessCategory.VO.bits, "SFU 1 second requested slot was clipped by frame budget");

        // Causality guard check
        boolean threw = false;
        try {
            dba.stepMicroframe(
                    3000L,
                    mfu,
                    new AmpduTransceiver.WirelessCycleBatch(
                            3000L, fc, List.of(new Sfu.DecodedArrival(pSfu1, 3001.0))),
                    metrics);
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        check(threw, "PON microframe must reject arrivals completing after frame boundary");
    }

    private static AmpduTransceiver.ArrivalForecast[][] emptyForecasts(int sfus) {
        AmpduTransceiver.ArrivalForecast[][] res = new AmpduTransceiver.ArrivalForecast[sfus][AccessCategory.ORDER.length];
        for (AmpduTransceiver.ArrivalForecast[] row : res) {
            Arrays.fill(row, AmpduTransceiver.ArrivalForecast.EMPTY);
        }
        return res;
    }
}
