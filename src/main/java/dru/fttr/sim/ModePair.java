package dru.fttr.sim;

public enum ModePair {
    RRU_ONLY(ResourceMode.RRU),
    DRU_ONLY(ResourceMode.DRU);

    private final ResourceMode mode;

    ModePair(ResourceMode mode) {
        this.mode = mode;
    }

    public ResourceMode modeAt(int subblockIndex) {
        return mode;
    }

    public boolean isHybrid() {
        return false;
    }
}
