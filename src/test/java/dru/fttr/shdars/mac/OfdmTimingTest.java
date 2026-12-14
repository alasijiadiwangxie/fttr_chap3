package dru.fttr.shdars.mac;

import dru.fttr.shdars.config.SimulationConfig;
import dru.fttr.shdars.phy.RuTree80MHz.RuSize;

import static dru.fttr.shdars.TestSupport.check;
import static dru.fttr.shdars.TestSupport.near;
import static dru.fttr.shdars.mac.UlTbPpduTiming.*;

/** 独立手算帧交换、净载荷与整包边界。 */
public final class OfdmTimingTest {
    private OfdmTimingTest() {}

    public static void main(String[] args) {
        runAll();
        System.out.println("[PASS] OFDM timing, bit budget and packet boundaries");
    }

    public static void runAll() {
        var cfg = SimulationConfig.defaults();
        int symbols = availableDataSymbols(cfg);
        check(symbols == 57, "1 ms less 216 us overhead");
        near(839.2, transmissionUs(cfg), 1e-12, "64 us preamble plus 57 symbols");
        near(907.2, ppduDecodeReadyOffsetUs(cfg), 1e-12, "decode after trigger, SIFS and transmission");
        check(216 + symbols * 13.6 <= 1000 && 216 + (symbols + 1) * 13.6 > 1000, "last whole symbol");
        check(firstEligiblePonFrameStartUs(907.2, 125) == 1000, "advance to the next boundary");
        check(firstEligiblePonFrameStartUs(1000, 125) == 1000, "exact boundary");
        check(firstEligiblePonFrameStartUs(1000.01, 125) == 1125, "late by 10 ns");

        int data = RuSize.RU242.dataTones;
        check(data == 234 && RuSize.RU242.tones - data == 8, "pilot exclusion");
        int[] perSymbol = {117, 234, 351, 468, 702, 936, 1053, 1170, 1404, 1560, 1755, 1950};
        for (int i = 0; i < perSymbol.length; i++) {
            check(payloadBits(data, 1, 1, i) == perSymbol[i], "single stream RU242 MCS " + i);
        }
        check(payloadBits(data, symbols, 2, 9) == 177840, "234 * 57 * 2 * 20/3");
        check(packetCapacity(data, symbols, 2, 9, 9600) == 18, "1200 B");
        check(packetCapacity(data, symbols, 2, 9, 12000) == 14, "1500 B");
        check(packetCapacity(data, symbols, 2, 9, 2048) == 86, "256 B");
        check(payloadBits(RuSize.RU106.dataTones, 3, 1, 9) == 2040, "102 data tones");
        check(payloadBits(RuSize.RU52.dataTones, 1, 2, 11) == 800, "48 * 2 * 25/3");
        check(payloadBits(RuSize.RU26.dataTones, 1, 1, 0) == 12, "24 data tones");
        check(packetCapacity(data, 1, 1, 9, 1560) == 1, "exact fit");
        check(packetCapacity(data, 1, 1, 9, 1561) == 0, "one bit short");
        check(payloadBits(data, 0, 1, 9) == 0, "no data symbols");
    }
}
