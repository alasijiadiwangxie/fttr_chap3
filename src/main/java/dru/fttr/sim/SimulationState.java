package dru.fttr.sim;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class SimulationState {
    private final List<Sfu> sfus;
    private final List<Sta> stas;

    private SimulationState(List<Sfu> sfus, List<Sta> stas) {
        this.sfus = sfus;
        this.stas = stas;
    }

    public static SimulationState create(SimConfig config, Random random) {
        List<Sfu> sfus = new ArrayList<>();
        List<Sta> stas = new ArrayList<>();
        PriorityClass[] assignment = {
                PriorityClass.VO, PriorityClass.VI, PriorityClass.BE, PriorityClass.BK,
                PriorityClass.VO, PriorityClass.VI, PriorityClass.BE, PriorityClass.BK
        };
        double[] basePattern = {32.0, 30.0, 28.0, 26.0, 31.0, 29.0, 27.0, 25.0};
        int id = 0;
        for (int sfu = 0; sfu < config.sfuCount; sfu++) {
            sfus.add(new Sfu(sfu));
            for (int local = 0; local < config.staPerSfu; local++) {
                PriorityClass priority = assignment[local % assignment.length];
                double base = basePattern[local % basePattern.length] + random.nextGaussian() * 0.4;
                stas.add(new Sta(id++, sfu, priority, base));
            }
        }
        return new SimulationState(sfus, stas);
    }

    public List<Sta> allStas() {
        return Collections.unmodifiableList(stas);
    }

    public List<Sfu> sfus() {
        return Collections.unmodifiableList(sfus);
    }

    public Sfu sfu(int index) {
        return sfus.get(index);
    }

    public double totalQueueBits() {
        double total = 0.0;
        for (Sta sta : stas) {
            total += sta.queueBits();
        }
        return total;
    }
}
