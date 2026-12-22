package dev.gautomation.server.web;

import dev.gautomation.core.sim.World;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Deposit;
import dev.gautomation.core.world.Terrain;
import dev.gautomation.core.world.WorldMap;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * Mapa gerado. Os chunks são determinísticos pela seed, então o cliente pode guardá-los em cache
 * enquanto a seed não mudar. Com a névoa, chunks não explorados vêm vazios ({@code hidden}); quando
 * forem explorados, o WebSocket avisa ({@code explored}) e o cliente busca de novo.
 */
@RestController
@RequestMapping("/api/map")
public class MapController {

    /** Limite de chunks por requisição (16x16). */
    public static final int MAX_CHUNKS = 256;

    private final World world;

    public MapController(World world) {
        this.world = world;
    }

    public record TerrainInfo(String id, String name, String color) {}

    /** seed vai como texto: um long não cabe exato num número JS. */
    public record MapInfo(String seed, int chunkSize, List<TerrainInfo> terrains) {}

    /**
     * @param terrain      base64 de SIZE*SIZE bytes, linha a linha: índice em {@code terrains} de {@link MapInfo}
     * @param depositIndex base64 de SIZE*SIZE bytes: índice em {@code deposits}, ou 255 para nenhum
     * @param hidden       chunk ainda não explorado (névoa): vem sem terreno nem jazidas
     */
    public record ChunkView(int cx, int cy, String terrain, String depositIndex, List<Deposit> deposits, boolean hidden) {}

    public record ChunksResponse(String seed, List<ChunkView> chunks) {}

    @GetMapping
    public MapInfo info() {
        return new MapInfo(String.valueOf(world.map().seed()), Chunk.SIZE,
                Arrays.stream(Terrain.values()).map(t -> new TerrainInfo(t.id(), t.label(), t.color())).toList());
    }

    /** Chunks do retângulo [cx0..cx1] x [cy0..cy1], inclusive. */
    @GetMapping("/chunks")
    public ChunksResponse chunks(@RequestParam int cx0, @RequestParam int cy0,
                                 @RequestParam int cx1, @RequestParam int cy1) {
        long w = (long) cx1 - cx0 + 1, h = (long) cy1 - cy0 + 1;
        if (w <= 0 || h <= 0 || w * h > MAX_CHUNKS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Retângulo inválido ou com mais de " + MAX_CHUNKS + " chunks");
        }
        WorldMap map = world.map();   // uma referência só: todos os chunks da resposta são da mesma seed
        Base64.Encoder b64 = Base64.getEncoder();
        List<ChunkView> out = new ArrayList<>((int) (w * h));
        for (int cy = cy0; cy <= cy1; cy++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                if (!world.isVisible(cx, cy)) {
                    out.add(new ChunkView(cx, cy, null, null, List.of(), true));
                    continue;
                }
                Chunk c = map.chunk(cx, cy);
                out.add(new ChunkView(cx, cy, b64.encodeToString(c.terrainBytes()),
                        b64.encodeToString(c.depositIndexBytes()), c.deposits(), false));
            }
        }
        return new ChunksResponse(String.valueOf(map.seed()), out);
    }
}
