package dru.fttr.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SubblockPlan {
    public final int subblockIndex;
    public final ResourceMode mode;
    public final List<Allocation> allocations = new ArrayList<>();
    public int usedTones;
    private double nextRruStartBin;
    private final double[] occupiedBins = new double[36];
    private final Map<Integer, Integer> countByRuSize = new HashMap<>();

    SubblockPlan(int subblockIndex, ResourceMode mode) {
        this.subblockIndex = subblockIndex;
        this.mode = mode;
    }

    void add(Allocation allocation) {
        allocations.add(allocation);
        usedTones += (int) ResourceMask.equivBins(allocation.ruSize);
        if (allocation.mode == ResourceMode.RRU) {
            nextRruStartBin += ResourceMask.equivBins(allocation.ruSize);
            for (int i = 0; i < occupiedBins.length; i++) {
                occupiedBins[i] += allocation.mask[i];
            }
        }
        countByRuSize.merge(allocation.ruSize, 1, Integer::sum);
    }

    public boolean canPlaceRruMask(double[] mask) {
        for (int i = 0; i < occupiedBins.length; i++) {
            if (occupiedBins[i] + mask[i] > 1.0 + 1e-9) {
                return false;
            }
        }
        return true;
    }

    public double nextRruStartBin() {
        return nextRruStartBin;
    }

    public double nextPackedStartBin() {
        return ResourceMask.equivBins(usedTones);
    }

    public int countByRuSize(int ruSize) {
        return countByRuSize.getOrDefault(ruSize, 0);
    }

    double totalScore() {
        double score = 0.0;
        for (Allocation allocation : allocations) {
            score += allocation.score;
        }
        return score;
    }
}
