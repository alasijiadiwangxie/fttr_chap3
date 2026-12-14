package dru.fttr.shdars.phy;

import dru.fttr.shdars.phy.RuTree80MHz.RuMode;
import dru.fttr.shdars.phy.RuTree80MHz.SubblockModeLayout;

import java.util.Arrays;
import java.util.BitSet;

import static dru.fttr.shdars.TestSupport.check;

public final class Ru242TonePlanTest {
    private Ru242TonePlanTest() {}

    public static void runAll() {
        check(SubblockModeLayout.candidatesFor(1, true, true).size() == 2, "one mode per 80 MHz");
        check(SubblockModeLayout.candidatesFor(2, true, true).size() == 4, "all 160 MHz layouts");
        check(SubblockModeLayout.candidatesFor(2, true, false).stream().noneMatch(SubblockModeLayout::isHybrid),
                "full-mode DARS excludes RD and DR");
        for (var layout : SubblockModeLayout.values()) {
            BitSet used = new BitSet();
            for (int b = 0; b < layout.subblocks; b++) {
                for (int i = 0; i < 4; i++) verifySlot(used, layout.modeAt(b), b, i);
            }
            check(used.cardinality() == layout.subblocks * 4 * 242, "full band tone budget");
        }
    }

    private static void verifySlot(BitSet used, RuMode mode, int block, int slot) {
        Ru242TonePlan plan = Ru242TonePlan.of(mode, slot);
        check(plan == Ru242TonePlan.of(plan.node), "tree node resolves to the same slot");
        int[] bins = new int[144];
        int[] segments = new int[4];
        int[] occupied = new int[242];
        for (int k = 0; k < occupied.length; k++) {
            int tone = k < 234 ? plan.dataTone(k) : plan.pilotTone(k - 234);
            check(Math.abs(tone) >= 16 && Math.abs(tone) <= 500, "guard/DC exclusion");
            int absolute = 512 + tone + block * 1024;
            check(!used.get(absolute), "data and pilots must all be orthogonal");
            used.set(absolute);
            occupied[k] = tone;
            if (k < 234) {
                segments[(tone + 512) / 256]++;
                bins[(tone + 512) * 144 / 1024]++;
            }
        }
        Arrays.sort(occupied);
        for (int k = 1; k < 242; k++) {
            int gap = occupied[k] - occupied[k - 1];
            check(gap == (mode == RuMode.RRU ? 1 : k == 121 ? 36 : 4), "RU242 spacing");
        }
        int[][] regular = {{234,0,0,0},{2,232,0,0},{0,0,231,3},{0,0,0,234}};
        int[][] distributed = {{59,58,58,59},{59,58,58,59},{60,57,59,58},{58,59,57,60}};
        check(Arrays.equals(segments, (mode == RuMode.RRU ? regular : distributed)[slot]),
                "20 MHz counts from reference tone/pilot locations");
        for (int i = 0; i < 4; i++) check(plan.segmentWeight(i) == segments[i], "segment weights");
        int total = 0;
        for (int i = 0; i < plan.groupCount(); i++) {
            check(bins[plan.group(i)] == plan.weight(i), "only data tones enter the channel weights");
            total += plan.weight(i);
        }
        check(total == 234, "equal PHY payload tones");
    }
}
