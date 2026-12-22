package dev.gautomation.core.sim;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

/**
 * Avança o {@link World} a uma taxa fixa de ticks por segundo, numa única thread.
 * Depois de cada tick chama {@code afterTick} (ex.: para enviar o estado aos clientes).
 */
public final class TickLoop implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(TickLoop.class.getName());

    private final World world;
    private final int ticksPerSecond;
    private final LongConsumer afterTick;
    private ScheduledExecutorService executor;

    public TickLoop(World world, int ticksPerSecond, LongConsumer afterTick) {
        if (ticksPerSecond <= 0) throw new IllegalArgumentException("ticksPerSecond deve ser > 0");
        this.world = world;
        this.ticksPerSecond = ticksPerSecond;
        this.afterTick = afterTick;
    }

    public synchronized void start() {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "game-tick");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleAtFixedRate(this::step, 0, 1_000_000_000L / ticksPerSecond, TimeUnit.NANOSECONDS);
    }

    public synchronized boolean isRunning() {
        return executor != null;
    }

    private void step() {
        // uma exceção que escape cancela o agendamento; o loop precisa sobreviver a falhas pontuais
        try {
            world.tick();
            afterTick.accept(world.currentTick());
        } catch (Throwable t) {
            LOG.log(System.Logger.Level.ERROR, "Falha no tick " + world.currentTick(), t);
        }
    }

    @Override
    public synchronized void close() {
        if (executor == null) return;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(2, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        executor = null;
    }
}
