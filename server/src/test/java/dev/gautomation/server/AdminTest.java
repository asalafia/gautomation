package dev.gautomation.server;

import dev.gautomation.core.sim.World;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpResponse;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static dev.gautomation.server.TestAccounts.credentials;
import static dev.gautomation.server.TestAccounts.get;
import static dev.gautomation.server.TestAccounts.login;
import static dev.gautomation.server.TestAccounts.post;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ferramentas de administração: papéis, expulsão, bloqueio e posse das construções. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gautomation.data-dir=../data",
        "gautomation.docs-dir=../docs",
        "gautomation.save-every-seconds=0",
        "gautomation.world-seed=20261218",
        "gautomation.unlock-all=true",
        "spring.datasource.url=jdbc:h2:mem:gautomation-admin-test;DB_CLOSE_DELAY=-1"})
class AdminTest {

    @LocalServerPort int port;
    @Autowired World world;
    @Autowired JsonMapper json;

    private String chief;

    /** Uma conexão com o que chegou nela e o motivo do fechamento. */
    private final class Client extends TextWebSocketHandler {
        final BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
        final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        final WebSocketSession ws;

        Client(String cookie) throws Exception {
            ws = TestAccounts.connect(port, cookie, this);
            next("people");   // já está no mundo
        }

        @Override
        protected void handleTextMessage(WebSocketSession s, TextMessage m) {
            inbox.add(json.readTree(m.getPayload()));
        }

        @Override
        public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
            closed.complete(status);
        }

        JsonNode next(String type) throws InterruptedException {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < end) {
                JsonNode m = inbox.poll(100, TimeUnit.MILLISECONDS);
                if (m != null && m.path("type").asString().equals(type)) return m;
            }
            throw new AssertionError("nenhuma mensagem '" + type + "' em 5 s");
        }
    }

    @BeforeEach
    void firstAccountIsAdmin() throws Exception {
        chief = login(port, "chefe");
    }

    private JsonNode row(String name) throws Exception {
        HttpResponse<String> r = get(port, "/api/admin/players", chief);
        assertEquals(200, r.statusCode(), r.body());
        return json.readTree(r.body()).valueStream().filter(p -> p.path("name").asString().equals(name)).findFirst().orElseThrow();
    }

    private HttpResponse<String> act(String cookie, long id, String action, String body) throws Exception {
        return post(port, "/api/admin/players/" + id + "/" + action, body, cookie);
    }

    private void refused(int status, String error, HttpResponse<String> r) {
        assertEquals(status, r.statusCode(), r.body());
        assertEquals(error, json.readTree(r.body()).path("error").asString());
    }

    @Test
    void onlyAdminsMayUseTheTools() throws Exception {
        String guest = login(port, "curioso");
        long id = row("curioso").path("id").asLong();
        assertEquals(401, get(port, "/api/admin/players", null).statusCode());
        assertEquals(403, get(port, "/api/admin/players", guest).statusCode());
        for (String action : new String[]{"admin", "blocked", "kick", "transfer"}) {
            refused(403, "NOT_ADMIN", act(guest, id, action, "{\"on\":true}"));
            refused(401, "NOT_LOGGED_IN", act(null, id, action, "{\"on\":true}"));
        }
        assertFalse(row("curioso").path("admin").asBoolean());
        refused(400, "BAD_REQUEST", act(chief, id, "admin", "{}"));
        refused(404, "UNKNOWN_PLAYER", act(chief, 999_999, "kick", null));
    }

    @Test
    void roleChangesApplyAtOnceAndAnAdminAlwaysRemains() throws Exception {
        String cookie = login(port, "ajudante");
        Client c = new Client(cookie);
        long id = row("ajudante").path("id").asLong(), chiefId = row("chefe").path("id").asLong();
        assertTrue(row("ajudante").path("online").asBoolean());

        refused(409, "LAST_ADMIN", act(chief, chiefId, "admin", "{\"on\":false}"));
        assertEquals(200, act(chief, id, "admin", "{\"on\":true}").statusCode());
        assertTrue(c.next("role").path("admin").asBoolean());
        assertEquals(200, get(port, "/api/admin/players", cookie).statusCode(), "vale na hora, com a mesma sessão");
        refused(409, "IS_ADMIN", act(chief, id, "blocked", "{\"on\":true}"));

        assertEquals(200, act(chief, id, "admin", "{\"on\":false}").statusCode());
        assertFalse(c.next("role").path("admin").asBoolean());
        assertEquals(403, get(port, "/api/admin/players", cookie).statusCode());
        c.ws.close();
    }

    @Test
    void kickedMayReturnAndBlockedMayNot() throws Exception {
        String cookie = login(port, "encrenca");
        Client c = new Client(cookie);
        long id = row("encrenca").path("id").asLong(), chiefId = row("chefe").path("id").asLong();
        refused(409, "SELF", act(chief, chiefId, "kick", null));
        refused(409, "SELF", act(chief, chiefId, "blocked", "{\"on\":true}"));

        assertEquals(200, act(chief, id, "kick", null).statusCode());
        assertEquals("kicked", c.closed.get(5, TimeUnit.SECONDS).getReason());
        assertEquals(401, get(port, "/api/auth/me", cookie).statusCode());
        cookie = login(port, "encrenca");
        c = new Client(cookie);

        assertEquals(200, act(chief, id, "blocked", "{\"on\":true}").statusCode());
        assertEquals("blocked", c.closed.get(5, TimeUnit.SECONDS).getReason());
        assertEquals(401, get(port, "/api/auth/me", cookie).statusCode());
        refused(403, "BLOCKED", post(port, "/api/auth/login", credentials("encrenca", TestAccounts.PASSWORD), null));
        refused(401, "WRONG_CREDENTIALS", post(port, "/api/auth/login", credentials("encrenca", "outra-senha"), null));
        refused(409, "IS_BLOCKED", act(chief, id, "admin", "{\"on\":true}"));

        assertEquals(200, act(chief, id, "blocked", "{\"on\":false}").statusCode());
        assertEquals(200, post(port, "/api/auth/login", credentials("encrenca", TestAccounts.PASSWORD), null).statusCode());
    }

    @Test
    void transferChangesTheOwnerForEveryone() throws Exception {
        Client from = new Client(login(port, "veterana")), to = new Client(login(port, "novata"));
        login(port, "ausente");
        long a = row("veterana").path("id").asLong(), b = row("novata").path("id").asLong();
        long building = world.call(w -> {
            for (int y = 4; y < 300; y++) {
                for (int x = 4; x < 300; x++) {
                    var r = w.place(a, "fornalha", x, y, 0);
                    if (r.isOk()) return r.building().id();
                }
            }
            throw new AssertionError("sem lugar livre");
        }).get(5, TimeUnit.SECONDS);
        assertEquals(1, row("veterana").path("buildings").asInt());

        refused(409, "BAD_TARGET", act(chief, a, "transfer", "{\"to\":" + row("ausente").path("id").asLong() + "}"));
        refused(404, "UNKNOWN_PLAYER", act(chief, a, "transfer", "{\"to\":999999}"));
        HttpResponse<String> r = act(chief, a, "transfer", "{\"to\":" + b + "}");
        assertEquals(1, json.readTree(r.body()).path("count").asInt());
        JsonNode e = to.next("ownerChanged");
        assertEquals(a, e.path("from").asLong());
        assertEquals(b, e.path("to").asLong());
        assertEquals(b, world.call(w -> w.buildings().get(building).owner()).get(5, TimeUnit.SECONDS));

        assertEquals(200, act(chief, b, "transfer", "{\"to\":null}").statusCode());
        assertTrue(to.next("ownerChanged").path("to").isNull());
        assertEquals(0, row("novata").path("buildings").asInt());
        from.ws.close();
        to.ws.close();
    }
}
