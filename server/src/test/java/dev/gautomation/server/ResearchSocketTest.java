package dev.gautomation.server;

import dev.gautomation.core.sim.World;
import dev.gautomation.core.world.Chunk;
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
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pesquisa pelo WebSocket, sem sandbox: estado inicial, bloqueio, coleta à mão e escolha da pesquisa. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gautomation.data-dir=../data",
        "gautomation.docs-dir=../docs",
        "gautomation.save-every-seconds=0",
        "gautomation.world-seed=20261218",
        "spring.datasource.url=jdbc:h2:mem:gautomation-research-test;DB_CLOSE_DELAY=-1"})
class ResearchSocketTest {

    @LocalServerPort int port;
    @Autowired World world;
    @Autowired JsonMapper json;

    private final BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
    private WebSocketSession ws;

    @BeforeEach
    void connect() throws Exception {
        ws = TestAccounts.connect(port, TestAccounts.login(port, "pesquisadora"), new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession s, TextMessage m) {
                inbox.add(json.readTree(m.getPayload()));
            }
        });
    }

    @AfterEach
    void close() throws Exception {
        ws.close();
    }

    private JsonNode next(String type, Predicate<JsonNode> also) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            JsonNode m = inbox.poll(100, TimeUnit.MILLISECONDS);
            if (m != null && m.path("type").asString().equals(type) && also.test(m)) return m;
        }
        throw new AssertionError("nenhuma mensagem '" + type + "' em 5 s");
    }

    private void send(String text) throws Exception {
        ws.sendMessage(new TextMessage(text));
    }

    /** O id do personagem deste teste, achado pelo nome. */
    private long pid() throws Exception {
        return world.call(w -> w.avatars().views().stream().filter(a -> a.name().equals("pesquisadora"))
                .findFirst().orElseThrow().playerId()).get(5, TimeUnit.SECONDS);
    }

    @Test
    void collectAndResearch() throws Exception {
        JsonNode first = next("research", m -> true);
        assertTrue(first.path("completed").toString().contains("coleta_manual"), first.toString());
        JsonNode me = next("me", m -> m.has("x"));
        assertTrue(me.path("nearCore").asBoolean(), "o personagem nasce ao lado do Núcleo");
        double homeX = me.path("x").asDouble(), homeY = me.path("y").asDouble();
        long pid = pid();

        int[] iron = world.call(w -> {
            for (int y = -100; y < 100; y++) {
                for (int x = -100; x < 100; x++) {
                    Chunk c = w.map().chunkAtTile(x, y);
                    int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
                    if (d != Chunk.NO_DEPOSIT && c.deposits().get(d).resource().equals("jazida_ferro")) return new int[]{x, y};
                }
            }
            return null;
        }).get(5, TimeUnit.SECONDS);

        send("{\"type\":\"place\",\"reqId\":1,\"machine\":\"mineradora\",\"x\":" + iron[0] + ",\"y\":" + iron[1] + "}");
        assertEquals("LOCKED", next("rejected", m -> m.path("reqId").asLong() == 1).path("reason").asString());

        // coleta à mão: só perto da jazida, e vai para a mochila
        world.call(w -> w.avatars().teleport(pid, iron[0] + 30.5, iron[1] + 0.5)).get(5, TimeUnit.SECONDS);
        String collect = "{\"type\":\"collect\",\"reqId\":2,\"x\":" + iron[0] + ",\"y\":" + iron[1] + "}";
        send(collect);
        assertEquals("TOO_FAR", next("rejected", m -> m.path("reqId").asLong() == 2).path("reason").asString());
        world.call(w -> w.avatars().teleport(pid, iron[0] + 1.5, iron[1] + 0.5)).get(5, TimeUnit.SECONDS);
        Thread.sleep(300);   // o servidor ignora coletas pedidas rápido demais
        send(collect.replace("\"reqId\":2", "\"reqId\":3"));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        JsonNode full = null;
        while (full == null && System.nanoTime() < end) {
            JsonNode m = next("me", x -> true);
            if (m.path("backpack").path("minerio_ferro").asInt() >= 1) full = m;
        }
        assertTrue(full != null, "a coleta não encheu a mochila");
        send("{\"type\":\"stopCollect\"}");

        // no Núcleo, entrega a mochila; a pesquisa usa o que foi entregue
        send("{\"type\":\"deposit\",\"reqId\":4}");
        assertEquals("FAR_FROM_CORE", next("rejected", m -> m.path("reqId").asLong() == 4).path("reason").asString());
        world.call(w -> w.avatars().teleport(pid, homeX, homeY)).get(5, TimeUnit.SECONDS);
        send("{\"type\":\"deposit\",\"reqId\":5}");
        JsonNode deposited = next("done", m -> m.path("reqId").asLong() == 5);
        assertTrue(deposited.path("count").asInt() >= 1);

        send("{\"type\":\"research\",\"reqId\":6,\"tech\":\"esteiras_1\"}");
        assertEquals("LOCKED", next("rejected", m -> m.path("reqId").asLong() == 6).path("reason").asString());
        send("{\"type\":\"research\",\"reqId\":7,\"tech\":\"fundicao\"}");
        JsonNode r = next("research", m -> m.path("current").asString("").equals("fundicao"));
        assertTrue(r.path("progress").path("fundicao").path("minerio_ferro").asInt() >= 1, r.toString());

        // construir: com a pesquisa pronta, ainda precisa de alcance e de material na mochila
        world.call(w -> {
            var st = w.snapshot();
            w.restore(new dev.gautomation.core.sim.WorldState(st.formatVersion(), st.tick(), st.seed(), st.buildings(),
                    st.nextBuildingId(), st.states(), dev.gautomation.core.research.ResearchState.allDone(),
                    st.avatars(), st.explored()));
            w.avatars().teleport(pid, iron[0] + 3.5, iron[1] + 0.5);
            return null;
        }).get(5, TimeUnit.SECONDS);
        String place = "{\"type\":\"place\",\"reqId\":8,\"machine\":\"mineradora\",\"x\":" + iron[0] + ",\"y\":" + iron[1] + "}";
        send(place);
        assertEquals("TOO_EXPENSIVE", next("rejected", m -> m.path("reqId").asLong() == 8).path("reason").asString());
        world.call(w -> w.avatars().give(pid, "minerio_ferro", 12) + w.avatars().give(pid, "madeira", 5)).get(5, TimeUnit.SECONDS);
        send(place.replace("\"reqId\":8", "\"reqId\":9"));
        assertEquals(iron[0], next("placed", m -> true).path("building").path("x").asInt());
        JsonNode after = next("me", m -> m.path("carried").asInt() >= 0 && !m.path("backpack").has("madeira"));
        assertTrue(after.path("backpack").path("minerio_ferro").asInt() <= 2, after.toString());

        // a névoa recua por onde o personagem passa
        world.call(w -> w.avatars().teleport(pid, 40 * Chunk.SIZE + 0.5, 40 * Chunk.SIZE + 0.5)).get(5, TimeUnit.SECONDS);
        JsonNode explored = next("explored", m -> true);
        assertEquals(2 * 25, explored.path("chunks").size());

        // metas: a entrega usa o estoque do Núcleo; cumprir avisa a todos
        world.call(w -> {
            w.goals().current().deliver().forEach((k, v) -> w.research().store(k, v));
            return null;
        }).get(5, TimeUnit.SECONDS);
        send("{\"type\":\"deliverGoal\",\"reqId\":10}");
        JsonNode reached = next("goalReached", m -> true);
        assertEquals("base_operacoes", reached.path("goal").asString());
        assertEquals(2, reached.path("level").asInt());
        assertEquals("metalurgia", next("goals", m -> m.path("level").asInt() == 2).path("current").asString());
        send("{\"type\":\"deliverGoal\",\"reqId\":11}");
        assertEquals("NOTHING_TO_DELIVER", next("rejected", m -> m.path("reqId").asLong() == 11).path("reason").asString());
    }
}
