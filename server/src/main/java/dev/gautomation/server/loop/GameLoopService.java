package dev.gautomation.server.loop;

import dev.gautomation.core.sim.TickLoop;
import dev.gautomation.core.sim.World;
import dev.gautomation.server.config.GameProperties;
import dev.gautomation.server.persistence.SaveService;
import dev.gautomation.server.ws.GameSocketHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Liga o loop de ticks do core ao ciclo de vida do Spring, ao WebSocket e ao salvamento. */
@Component
public class GameLoopService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GameLoopService.class);

    private final World world;
    private final SaveService saves;
    private final TickLoop loop;

    public GameLoopService(World world, GameProperties props, GameSocketHandler sockets, SaveService saves) {
        this.world = world;
        this.saves = saves;
        int broadcastEvery = Math.max(1, props.broadcastEveryTicks());
        int stateEvery = Math.max(1, props.stateEveryTicks());
        long saveEvery = (long) props.saveEverySeconds() * props.ticksPerSecond();
        world.setListener(sockets::broadcastEvent);
        this.loop = new TickLoop(world, props.ticksPerSecond(), tick -> {
            if (tick % broadcastEvery == 0) {
                sockets.broadcast(Map.of("type", "tick", "tick", tick, "online", sockets.online(),
                        "seed", String.valueOf(world.map().seed())));
            }
            if (tick % stateEvery == 0) sockets.sendViews(world);
            if (tick % broadcastEvery == 0) {
                sockets.broadcastResearchIfChanged(world);
                sockets.broadcastGoalsIfChanged(world);
                sockets.broadcastPowerLinesIfChanged(world);
                sockets.sendPeopleIfChanged(world);
            }
            if (saveEvery > 0 && tick % saveEvery == 0) {
                saves.saveAsync(world.snapshot(), "auto");
            }
        });
    }

    @Override
    public void start() {
        loop.start();
        log.info("Loop de simulação iniciado no tick {}", world.currentTick());
    }

    @Override
    public void stop() {
        loop.close();
        log.info("Loop de simulação parado no tick {}", world.currentTick());
        saves.shutdown(world.snapshot());
    }

    @Override
    public boolean isRunning() {
        return loop.isRunning();
    }
}
