package dru.fttr.shdars.phy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * 80 MHz 子块系统级资源树（RRU 连续对齐树与 DRU 正交等距交织树）及子块模式组合定义。
 */
public final class RuTree80MHz {
    public static final int TONE_GROUPS = 144;
    private static final int GROUPS_PER_20MHZ = 36;

    public enum RuMode {
        RRU, DRU
    }

    /**
     * 支持 80 MHz 单子块（SINGLE_RRU / SINGLE_DRU）与 160 MHz 双子块（RRU_RRU / DRU_DRU / RRU_DRU / DRU_RRU）统一表示。
     */
    public enum SubblockModeLayout {
        SINGLE_RRU(1, new RuMode[]{RuMode.RRU}),
        SINGLE_DRU(1, new RuMode[]{RuMode.DRU}),
        RRU_RRU(2, new RuMode[]{RuMode.RRU, RuMode.RRU}),
        DRU_DRU(2, new RuMode[]{RuMode.DRU, RuMode.DRU}),
        RRU_DRU(2, new RuMode[]{RuMode.RRU, RuMode.DRU}),
        DRU_RRU(2, new RuMode[]{RuMode.DRU, RuMode.RRU});

        private static final List<SubblockModeLayout> MODES_80 = List.of(SINGLE_RRU, SINGLE_DRU);
        private static final List<SubblockModeLayout> MODES_160 = List.of(RRU_RRU, DRU_DRU, RRU_DRU, DRU_RRU);

        public final int subblocks;
        private final RuMode[] blockModes;

        SubblockModeLayout(int subblocks, RuMode[] blockModes) {
            this.subblocks = subblocks;
            this.blockModes = blockModes;
        }

        public RuMode modeAt(int block) {
            return blockModes[block];
        }

        public boolean isHybrid() {
            return subblocks == 2 && blockModes[0] != blockModes[1];
        }

        public boolean usesDru() {
            for (RuMode mode : blockModes) {
                if (mode == RuMode.DRU) {
                    return true;
                }
            }
            return false;
        }

        public static List<SubblockModeLayout> candidatesFor(int subblockCount, boolean allowDru, boolean allowHybrid) {
            if (subblockCount != 1 && subblockCount != 2) throw new IllegalArgumentException("expected 80/160 MHz");
            List<SubblockModeLayout> all = subblockCount == 1 ? MODES_80 : MODES_160;
            List<SubblockModeLayout> filtered = new ArrayList<>(all.size());
            for (SubblockModeLayout layout : all) {
                if (!allowDru && layout.usesDru()) {
                    continue;
                }
                if (!allowHybrid && layout.isHybrid()) {
                    continue;
                }
                filtered.add(layout);
            }
            return List.copyOf(filtered);
        }

        public static SubblockModeLayout pureRruDefault(int subblockCount) {
            return subblockCount == 1 ? SINGLE_RRU : RRU_RRU;
        }
    }

    public enum RuSize {
        RU26(26, 24, 2.0, 0.0),
        RU52(52, 48, 4.0, 52.0),
        RU106(106, 102, 8.0, 53.0),
        RU242(242, 234, 20.0, 60.5),
        RU484(484, 468, 40.0, 69.1),
        RU996(996, 980, 80.0, 0.0);

        public final int tones;
        public final int dataTones;
        public final double rruPsdWidthMhz;
        public final double druPsdWidthMhz;

        RuSize(int tones, int dataTones, double rruPsdWidthMhz, double druPsdWidthMhz) {
            this.tones = tones;
            this.dataTones = dataTones;
            this.rruPsdWidthMhz = rruPsdWidthMhz;
            this.druPsdWidthMhz = druPsdWidthMhz;
        }
    }

    public record RuNode(
            int id,
            RuMode mode,
            RuSize size,
            int[] groups,
            List<RuNode> children,
            int coveredSegments20Mhz) {
        public double independentGroupCount(double freqCorrelation) {
            if (freqCorrelation <= 0.0 || groups.length <= 1) {
                return groups.length;
            }
            double covSum = 0.0;
            for (int left : groups) {
                for (int right : groups) {
                    covSum += Math.pow(freqCorrelation, Math.abs(left - right));
                }
            }
            return (double) (groups.length * groups.length) / covSum;
        }
    }

    public static final RuTree80MHz RRU_TREE = new RuTree80MHz(RuMode.RRU);
    public static final RuTree80MHz DRU_TREE = new RuTree80MHz(RuMode.DRU);

    public final RuMode mode;
    public final RuNode root;
    public final List<RuNode> nodes;
    public final List<RuNode> slots242;
    private final List<RuNode> builder = new ArrayList<>();

    private RuTree80MHz(RuMode mode) {
        this.mode = mode;
        int[] all = new int[TONE_GROUPS];
        Arrays.setAll(all, i -> i);
        this.root = (mode == RuMode.RRU) ? buildRru(RuSize.RU996, all) : buildDru(null, all);
        this.nodes = List.copyOf(builder);
        this.slots242 = nodes.stream().filter(n -> n.size() == RuSize.RU242).toList();
    }

    public static RuTree80MHz of(RuMode mode) {
        return mode == RuMode.RRU ? RRU_TREE : DRU_TREE;
    }

    private RuNode buildRru(RuSize size, int[] groups) {
        List<RuNode> children = switch (size) {
            case RU996 -> splitHalvesRru(RuSize.RU484, groups);
            case RU484 -> splitHalvesRru(RuSize.RU242, groups);
            case RU242 -> List.of(
                    buildRru(RuSize.RU106, Arrays.copyOfRange(groups, 0, 16)),
                    buildRru(RuSize.RU26, Arrays.copyOfRange(groups, 16, 20)),
                    buildRru(RuSize.RU106, Arrays.copyOfRange(groups, 20, 36)));
            case RU106 -> splitHalvesRru(RuSize.RU52, groups);
            case RU52 -> splitHalvesRru(RuSize.RU26, groups);
            case RU26 -> List.of();
        };
        return registerNode(RuMode.RRU, size, groups, children);
    }

    private List<RuNode> splitHalvesRru(RuSize childSize, int[] groups) {
        int mid = groups.length / 2;
        return List.of(
                buildRru(childSize, Arrays.copyOfRange(groups, 0, mid)),
                buildRru(childSize, Arrays.copyOfRange(groups, mid, groups.length)));
    }

    private RuNode buildDru(RuSize size, int[] groups) {
        List<RuNode> children;
        if (size == RuSize.RU52) {
            children = List.of();
        } else {
            RuSize childSize = (size == null) ? RuSize.RU484 : switch (size) {
                case RU484 -> RuSize.RU242;
                case RU242 -> RuSize.RU106;
                case RU106 -> RuSize.RU52;
                default -> throw new IllegalArgumentException("Unsupported DRU split: " + size);
            };
            int[] usable = groups;
            if (size == RuSize.RU242) {
                usable = new int[32];
                System.arraycopy(groups, 0, usable, 0, 16);
                System.arraycopy(groups, 20, usable, 16, 16);
            }
            children = List.of(
                    buildDru(childSize, interleaveParity(usable, 0)),
                    buildDru(childSize, interleaveParity(usable, 1)));
        }
        return registerNode(RuMode.DRU, size, groups, children);
    }

    private static int[] interleaveParity(int[] src, int parityOffset) {
        int[] out = new int[src.length / 2];
        Arrays.setAll(out, idx -> src[idx * 2 + parityOffset]);
        return out;
    }

    private RuNode registerNode(RuMode mode, RuSize size, int[] groups, List<RuNode> children) {
        BitSet segs = new BitSet(4);
        for (int g : groups) {
            segs.set(g / GROUPS_PER_20MHZ);
        }
        RuNode node = new RuNode(builder.size(), mode, size, groups, children, Math.max(1, segs.cardinality()));
        builder.add(node);
        return node;
    }
}
