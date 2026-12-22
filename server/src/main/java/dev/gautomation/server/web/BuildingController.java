package dev.gautomation.server.web;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.sim.World;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Construções de uma região. A leitura é feita na thread do tick, então a lista e o {@code seq}
 * são do mesmo instante: o cliente ignora desta resposta o que já viu mudar em eventos com seq maior.
 * Colocar e remover é pelo WebSocket.
 */
@RestController
@RequestMapping("/api/buildings")
public class BuildingController {

    private static final long TIMEOUT_SECONDS = 5;

    private final World world;

    public BuildingController(World world) {
        this.world = world;
    }

    public record BuildingsResponse(String seed, long seq, List<Building> buildings) {}

    /** Construções que encostam nos chunks [cx0..cx1] x [cy0..cy1], inclusive (até 16x16 chunks). */
    @GetMapping
    public BuildingsResponse inChunks(@RequestParam int cx0, @RequestParam int cy0,
                                      @RequestParam int cx1, @RequestParam int cy1) {
        long w = (long) cx1 - cx0 + 1, h = (long) cy1 - cy0 + 1;
        if (w <= 0 || h <= 0 || w * h > MapController.MAX_CHUNKS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Retângulo inválido ou com mais de " + MapController.MAX_CHUNKS + " chunks");
        }
        try {
            return world.call(x -> new BuildingsResponse(String.valueOf(x.map().seed()), x.eventSeq(),
                            x.buildingsInChunks(cx0, cy0, cx1, cy1)))
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "O loop do jogo não respondeu");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Interrompido");
        }
    }
}
