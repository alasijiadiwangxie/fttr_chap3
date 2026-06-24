package dru.fttr.sim;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

public final class ResourceRules {
    public static final int[] RRU_SIZES = {26, 52, 106, 242, 484, 996};
    public static final int[] DRU_SIZES = {26, 52, 106, 242, 484};

    private ResourceRules() {
    }

    public static Set<Integer> allowedRuSizes(ModePair pair, ResourceMode mode, int subblockIndex) {
        if (mode == ResourceMode.DRU) {
            return orderedSet(DRU_SIZES);
        }
        return orderedSet(RRU_SIZES);
    }

    private static Set<Integer> orderedSet(int[] values) {
        LinkedHashSet<Integer> result = new LinkedHashSet<>();
        Arrays.stream(values).forEach(result::add);
        return result;
    }
}
