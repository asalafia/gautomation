package dev.gautomation.server;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.server.persistence.SaveService;
import dev.gautomation.server.persistence.SnapshotInfo;
import dev.gautomation.server.persistence.SnapshotRepository;
import dev.gautomation.server.web.MapController;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = {
        "gautomation.data-dir=../data",
        "gautomation.docs-dir=../docs",
        "gautomation.save-every-seconds=0",
        "spring.datasource.url=jdbc:h2:mem:gautomation-test;DB_CLOSE_DELAY=-1"})
class GautomationApplicationTest {

    @Autowired GameData data;
    @Autowired World world;
    @Autowired SaveService saves;
    @Autowired SnapshotRepository repo;
    @Autowired MapController mapController;

    @Autowired tools.jackson.databind.json.JsonMapper json;

    @Test
    void contextLoadsWithBaseData() {
        assertFalse(data.techs().isEmpty());
    }

    /** Save gravado antes dos fluidos e da pesquisa (formato 4): campos novos ausentes no JSON. */
    @Test
    void oldSaveJsonWithoutNewFieldsLoads() {
        String v4 = """
                {"formatVersion":4,"tick":1200,"seed":42,
                 "buildings":[{"id":1,"machine":"bau","x":10,"y":10,"rotation":0}],"nextBuildingId":2,
                 "states":[{"id":1,"recipe":null,"inputs":{"minerio_ferro":3},"outputs":{},"progress":0.0,
                            "running":false,"items":[]}]}""";
        WorldState s = json.readValue(v4, WorldState.class);
        assertEquals(0.0, s.states().getFirst().amount());
        World w = new World(data, s);
        WorldState now = w.snapshot();
        assertEquals(WorldState.CURRENT_FORMAT, now.formatVersion());
        assertEquals(java.util.Map.of("minerio_ferro", 3), now.states().getFirst().inputs());
        assertEquals(data.techs().keySet(), w.research().completed(), "mundo de antes da pesquisa: tudo pesquisado");
    }

    @Test
    void saveNowStoresCurrentTick() {
        SnapshotInfo info = saves.saveNow();
        assertEquals("manual", info.reason());
        assertEquals("base@0.1.0", info.packs());
        assertTrue(info.tick() <= world.currentTick());
        assertEquals(info.id(), repo.list(1).getFirst().id());
        assertEquals(info.tick(), repo.find(info.id()).orElseThrow().state().tick());
    }

    @Test
    void loadRestoresSnapshot() throws InterruptedException {
        SnapshotInfo old = repo.insert(new WorldState(WorldState.CURRENT_FORMAT, 7, 1234), "manual", "base@0.1.0");
        assertTrue(saves.load(old.id()).isPresent());
        // o comando roda no próximo tick (50 ms a 20 ticks/s)
        Thread.sleep(300);
        assertTrue(world.currentTick() >= 8 && world.currentTick() < 30, "tick = " + world.currentTick());
        assertEquals(1234, world.map().seed());
        assertTrue(saves.load(999_999).isEmpty());
    }

    @Test
    void mapApiReturnsRequestedChunks() {
        var r = mapController.chunks(-1, -1, 0, 0);
        assertEquals(String.valueOf(world.map().seed()), r.seed());
        assertEquals(4, r.chunks().size());
        assertTrue(r.chunks().stream().mapToInt(c -> c.deposits().size()).sum() >= 5, "área inicial sem jazidas");
        var c = r.chunks().getFirst();
        assertEquals(32 * 32, java.util.Base64.getDecoder().decode(c.terrain()).length);
        assertFalse(c.hidden());
        var far = mapController.chunks(60, 60, 60, 60).chunks().getFirst();
        assertTrue(far.hidden(), "ninguém foi até lá: névoa");
        assertEquals(null, far.terrain());
        assertThrows(ResponseStatusException.class, () -> mapController.chunks(0, 0, 16, 16));
        assertThrows(ResponseStatusException.class, () -> mapController.chunks(5, 0, 0, 0));
    }

    @Test
    void pruneKeepsOnlyRecentAutoSaves() {
        SnapshotInfo manual = repo.insert(WorldState.newWorld(1), "manual", "x");
        for (int i = 0; i < 5; i++) repo.insert(new WorldState(WorldState.CURRENT_FORMAT, i, 1), "auto", "x");
        repo.pruneAuto(2);
        List<SnapshotInfo> all = repo.list(500);
        assertEquals(2, all.stream().filter(s -> s.reason().equals("auto")).count());
        assertTrue(all.stream().anyMatch(s -> s.id() == manual.id()));
    }
}
