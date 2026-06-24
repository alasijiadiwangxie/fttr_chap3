package dru.fttr.sim;

public final class CycleBookkeeper {
    private final double[][] nextPregrantNewBits;
    private final double[][] nextActualNewArrivalBits;

    public CycleBookkeeper(int sfuCount, int priorityCount) {
        this.nextPregrantNewBits = new double[sfuCount][priorityCount];
        this.nextActualNewArrivalBits = new double[sfuCount][priorityCount];
    }

    public void recordWirelessSchedule(
            int cycle,
            int sfuIndex,
            PriorityClass priority,
            double expectedServedBits,
            double actualSuccessfulBits) {
        nextPregrantNewBits[sfuIndex][priority.index()] += expectedServedBits;
        nextActualNewArrivalBits[sfuIndex][priority.index()] += actualSuccessfulBits;
    }

    public CycleData advanceToCycle(int cycle) {
        double[][] pregrant = copy(nextPregrantNewBits);
        double[][] actual = copy(nextActualNewArrivalBits);
        clear(nextPregrantNewBits);
        clear(nextActualNewArrivalBits);
        return new CycleData(pregrant, actual);
    }

    private static double[][] copy(double[][] source) {
        double[][] result = new double[source.length][source[0].length];
        for (int i = 0; i < source.length; i++) {
            System.arraycopy(source[i], 0, result[i], 0, source[i].length);
        }
        return result;
    }

    private static void clear(double[][] values) {
        for (double[] row : values) {
            java.util.Arrays.fill(row, 0.0);
        }
    }

    public static final class CycleData {
        public final double[][] pregrantNewBits;
        public final double[][] actualNewArrivalBits;

        private CycleData(double[][] pregrantNewBits, double[][] actualNewArrivalBits) {
            this.pregrantNewBits = pregrantNewBits;
            this.actualNewArrivalBits = actualNewArrivalBits;
        }
    }
}
