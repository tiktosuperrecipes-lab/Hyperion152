package com.hyperion.render.lod;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import com.hyperion.core.HyperionStats;

/**
 * Arvores de mods, plantadas na thread do servidor (onde os mods esperam rodar) mas ainda no mundo falso, com um
 * limite de tempo por tick. A thread de geracao espera parada: o canvas nunca e usado pelas duas ao mesmo tempo.
 */
final class LodServerPlanting {

    private static final long BUDGET_NS = 2000000L;
    private static final double MAX_TICK_MS = 40.0D;
    private static final ConcurrentLinkedQueue<LodServerPlanting> QUEUE = new ConcurrentLinkedQueue<LodServerPlanting>();

    private final List<LodFeaturesGen.Planter> planters;
    private int index = 0;
    private boolean done = false;

    private LodServerPlanting(List<LodFeaturesGen.Planter> planters) {
        this.planters = planters;
    }

    /** Thread de geracao: espera o servidor plantar tudo. False se o trabalho foi cancelado antes. */
    static boolean run(List<LodFeaturesGen.Planter> planters, LodGenerator.Job job) throws InterruptedException {
        LodServerPlanting task = new LodServerPlanting(planters);
        QUEUE.offer(task);
        synchronized (task) {
            while (!task.done && job.isCurrent()) task.wait(100L);
            boolean ok = task.done;
            task.done = true; // abandonada: o servidor nao toca mais no canvas
            return ok;
        }
    }

    static void serverTick() {
        if (QUEUE.isEmpty() || HyperionStats.getAvgServerTickMs() > MAX_TICK_MS) return;
        long deadline = System.nanoTime() + BUDGET_NS;
        LodServerPlanting task;
        while ((task = QUEUE.peek()) != null) {
            synchronized (task) {
                while (!task.done) {
                    if (task.index >= task.planters.size()) {
                        task.done = true;
                        task.notifyAll();
                    } else if (!task.planters.get(task.index).step(true)) {
                        task.index++;
                    }
                    if (!task.done && System.nanoTime() > deadline) return;
                }
            }
            QUEUE.poll();
            if (System.nanoTime() > deadline) return;
        }
    }
}
