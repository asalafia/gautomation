package dev.gautomation.server;

import dev.gautomation.core.sim.World;
import dev.gautomation.server.persistence.SaveService;
import dev.gautomation.server.persistence.SnapshotInfo;
import dev.gautomation.server.web.BuildingController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Construção pelo WebSocket, de ponta a ponta: comando, evento, consulta, save e load. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gautomation.data-dir=../data",
        "gautomation.docs-dir=../docs",
        "gautomation.save-every-seconds=0",
        "gautomation.world-seed=20261218",
        "gautomation.unlock-all=true",
        "spring.datasource.url=jdbc:h2:mem:gautomation-build-test;DB_CLOSE_DELAY=-1"})
class BuildingSocketTest {

    @LocalServerPort int port;
    @Autowired World world;
    @Autowired BuildingController buildings;
    @Autowired SaveService saves;
    @Autowired JsonMapper json;

    private final BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
    private WebSocketSession ws;

    @BeforeEach
    void connect() throws Exception {
        ws = TestAccounts.connect(port, TestAccounts.login(port, "construtora"), new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession s, TextMessage m) {
                inbox.add(json.readTree(m.getPayload()));
            }
        });
        assertEquals("welcome", next("welcome").path("type").asString());
    }

    @AfterEach
    void close() throws Exception {
        ws.close();
    }

    /** Próxima mensagem do tipo pedido, ignorando as outras (ticks). */
    private JsonNode next(String type) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            JsonNode m = inbox.poll(100, TimeUnit.MILLISECONDS);
            if (m != null && m.path("type").asString().equals(type)) return m;
        }
        throw new AssertionError("nenhuma mensagem '" + type + "' em 5 s");
    }

    private void send(String text) throws Exception {
        ws.sendMessage(new TextMessage(text));
    }

    /** Um lugar onde cabe uma fornalha (2x2), achado na thread do tick. */
    private int[] freeSpot() throws Exception {
        return world.call(w -> {
            for (int y = 4; y < 300; y++) {
                for (int x = 4; x < 300; x++) {
                    if (w.buildings().check(w.map(), "fornalha", x, y, 0).isOk()) return new int[]{x, y};
                }
            }
            throw new AssertionError("sem lugar livre");
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void placeRejectRemoveAndQuery() throws Exception {
        int[] p = freeSpot();
        send("{\"type\":\"place\",\"reqId\":1,\"machine\":\"fornalha\",\"x\":" + p[0] + ",\"y\":" + p[1] + ",\"rotation\":0}");
        JsonNode placed = next("placed");
        long id = placed.path("building").path("id").asLong();
        assertEquals("fornalha", placed.path("building").path("machine").asString());
        assertEquals(p[0], placed.path("building").path("x").asInt());

        send("{\"type\":\"place\",\"reqId\":2,\"machine\":\"bau\",\"x\":" + (p[0] + 1) + ",\"y\":" + (p[1] + 1) + "}");
        JsonNode rejected = next("rejected");
        assertEquals(2, rejected.path("reqId").asLong());
        assertEquals("OCCUPIED", rejected.path("reason").asString());

        send("{\"type\":\"place\",\"reqId\":3,\"machine\":\"bau\",\"x\":\"a\",\"y\":0}");
        assertEquals("BAD_REQUEST", next("rejected").path("reason").asString());
        send("not json");
        assertNotNull(next("error"));

        int cx = Math.floorDiv(p[0], 32), cy = Math.floorDiv(p[1], 32);
        BuildingController.BuildingsResponse r = buildings.inChunks(cx, cy, cx, cy);
        assertTrue(r.buildings().stream().anyMatch(b -> b.id() == id));
        assertTrue(r.seq() >= placed.path("seq").asLong());

        send("{\"type\":\"remove\",\"reqId\":4,\"x\":" + (p[0] + 1) + ",\"y\":" + p[1] + "}");
        assertEquals(id, next("removed").path("building").path("id").asLong());
        assertTrue(buildings.inChunks(cx, cy, cx, cy).buildings().stream().noneMatch(b -> b.id() == id));
    }

    @Test
    void savedBuildingsComeBackOnLoad() throws Exception {
        int[] p = freeSpot();
        send("{\"type\":\"place\",\"reqId\":1,\"machine\":\"fornalha\",\"x\":" + p[0] + ",\"y\":" + p[1] + "}");
        long id = next("placed").path("building").path("id").asLong();
        SnapshotInfo snap = saves.saveNow();

        send("{\"type\":\"remove\",\"reqId\":2,\"x\":" + p[0] + ",\"y\":" + p[1] + "}");
        next("removed");

        assertTrue(saves.load(snap.id()).isPresent());
        next("reset");
        int cx = Math.floorDiv(p[0], 32), cy = Math.floorDiv(p[1], 32);
        assertTrue(buildings.inChunks(cx, cy, cx, cy).buildings().stream().anyMatch(b -> b.id() == id));
    }

    @Test
    void floodIsRateLimited() throws Exception {
        for (int i = 0; i < 60; i++) send("{\"type\":\"remove\",\"reqId\":" + i + ",\"x\":100000,\"y\":100000}");
        boolean limited = false;
        for (int i = 0; i < 60 && !limited; i++) limited = next("rejected").path("reason").asString().equals("RATE_LIMIT");
        assertTrue(limited);
    }

    @Test
    void viewStreamsFactoryStateAndInspectWorks() throws Exception {
        // mineradora sobre jazida, virada para leste, com um baú encostado na frente
        long[] ids = world.call(w -> {
            for (int y = -64; y <= 64; y++) {
                for (int x = -64; x <= 64; x++) {
                    if (w.buildings().check(w.map(), "mineradora", x, y, 1).isOk()
                            && w.buildings().check(w.map(), "bau", x + 2, y, 0).isOk()) {
                        return new long[]{w.place("mineradora", x, y, 1).building().id(),
                                w.place("bau", x + 2, y, 0).building().id(), x, y};
                    }
                }
            }
            throw new AssertionError("sem lugar");
        }).get(5, TimeUnit.SECONDS);
        int cx = Math.floorDiv((int) ids[2], 32), cy = Math.floorDiv((int) ids[3], 32);
        send("{\"type\":\"view\",\"cx0\":" + (cx - 1) + ",\"cy0\":" + (cy - 1) + ",\"cx1\":" + (cx + 1) + ",\"cy1\":" + (cy + 1) + "}");

        // espera o baú receber algo (a mineradora faz ~1 minério/s)
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean filled = false, minerSeen = false;
        while (System.nanoTime() < end && !(filled && minerSeen)) {
            JsonNode st = next("state");
            for (JsonNode m : st.path("m")) minerSeen |= m.get(0).asLong() == ids[0] && m.get(3).asString().startsWith("minerar_");
            for (JsonNode c : st.path("s")) filled |= c.get(0).asLong() == ids[1] && c.get(1).asInt() > 0;
        }
        assertTrue(minerSeen, "estado da mineradora não chegou");
        assertTrue(filled, "o baú não recebeu minério");

        send("{\"type\":\"inspect\",\"id\":" + ids[1] + "}");
        JsonNode chest = next("inspect");
        assertEquals("storage", chest.path("kind").asString());
        assertTrue(chest.path("inputs").size() > 0);

        send("{\"type\":\"setRecipe\",\"reqId\":9,\"id\":" + ids[0] + ",\"recipe\":\"engrenagem\"}");
        assertEquals("EXTRACTOR", next("rejected").path("reason").asString());
    }

    /** Outro jogador, sem ser administrador, com a própria caixa de mensagens. */
    private WebSocketSession other(String name, BlockingQueue<JsonNode> box) throws Exception {
        return TestAccounts.connect(port, TestAccounts.login(port, name), new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession s, TextMessage m) {
                box.add(json.readTree(m.getPayload()));
            }
        });
    }

    private static JsonNode await(BlockingQueue<JsonNode> box, java.util.function.Predicate<JsonNode> want) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            JsonNode m = box.poll(100, TimeUnit.MILLISECONDS);
            if (m != null && want.test(m)) return m;
        }
        throw new AssertionError("mensagem esperada não chegou em 5 s");
    }

    @Test
    void othersNeedPermissionToRemove() throws Exception {
        BlockingQueue<JsonNode> box = new LinkedBlockingQueue<>();
        WebSocketSession guest = other("visitante", box);
        try {
            long guestId = await(box, m -> m.path("type").asString().equals("people")).path("me").asLong();
            int[] p = freeSpot();
            send("{\"type\":\"place\",\"reqId\":1,\"machine\":\"fornalha\",\"x\":" + p[0] + ",\"y\":" + p[1] + "}");
            JsonNode placed = next("placed").path("building");
            assertTrue(placed.path("owner").asLong() > 0);

            String remove = "{\"type\":\"remove\",\"reqId\":2,\"x\":" + p[0] + ",\"y\":" + p[1] + "}";
            guest.sendMessage(new TextMessage(remove));
            assertEquals("NOT_OWNER", await(box, m -> m.path("type").asString().equals("rejected")).path("reason").asString());
            guest.sendMessage(new TextMessage("{\"type\":\"setRecipe\",\"reqId\":3,\"id\":" + placed.path("id").asLong() + ",\"recipe\":null}"));
            assertEquals("NOT_OWNER", await(box, m -> m.path("type").asString().equals("rejected")).path("reason").asString());

            send("{\"type\":\"trust\",\"reqId\":4,\"player\":" + guestId + ",\"on\":true}");
            JsonNode people = await(box, m -> m.path("type").asString().equals("people")
                    && m.path("list").valueStream().anyMatch(x -> x.path("allowsMe").asBoolean()));
            assertEquals(guestId, people.path("me").asLong());
            guest.sendMessage(new TextMessage(remove));
            assertEquals(placed.path("id").asLong(),
                    await(box, m -> m.path("type").asString().equals("removed")).path("building").path("id").asLong());

            send("{\"type\":\"trust\",\"reqId\":5,\"player\":999999,\"on\":true}");
            assertEquals("UNKNOWN_PLAYER", next("rejected").path("reason").asString());
        } finally {
            guest.close();
        }
    }
}
