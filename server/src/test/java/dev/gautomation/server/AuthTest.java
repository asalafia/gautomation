package dev.gautomation.server;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
import static dev.gautomation.server.TestAccounts.post;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Contas, sessões, permissões dos saves e o WebSocket exigindo login. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gautomation.data-dir=../data",
        "gautomation.docs-dir=../docs",
        "gautomation.save-every-seconds=0",
        "spring.datasource.url=jdbc:h2:mem:gautomation-auth-test;DB_CLOSE_DELAY=-1"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthTest {

    @LocalServerPort int port;
    @Autowired JsonMapper json;

    private JsonNode body(HttpResponse<String> r) {
        return json.readTree(r.body());
    }

    /** Roda primeiro: a primeira conta do servidor vira administradora. */
    @Test
    @Order(1)
    void accountsSessionsAndSavePermissions() throws Exception {
        HttpResponse<String> me = get(port, "/api/auth/me", null);
        assertEquals(401, me.statusCode());
        assertTrue(body(me).path("registration").asBoolean());

        HttpResponse<String> ana = post(port, "/api/auth/register", credentials("Ana", "segredo1"), null);
        assertEquals(200, ana.statusCode(), ana.body());
        assertTrue(body(ana).path("admin").asBoolean(), "a primeira conta é administradora");
        String setCookie = ana.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(setCookie.contains("HttpOnly") && setCookie.contains("SameSite=Strict"), setCookie);
        String anaCookie = TestAccounts.sessionCookie(ana);

        assertEquals("NAME_TAKEN", body(post(port, "/api/auth/register", credentials("ana", "outra-senha"), null)).path("error").asString());
        assertEquals("BAD_NAME", body(post(port, "/api/auth/register", credentials("a", "segredo1"), null)).path("error").asString());
        assertEquals("BAD_NAME", body(post(port, "/api/auth/register", credentials("<b>x</b>", "segredo1"), null)).path("error").asString());
        assertEquals("BAD_PASSWORD", body(post(port, "/api/auth/register", credentials("Davi", "123"), null)).path("error").asString());

        HttpResponse<String> bruno = post(port, "/api/auth/register", credentials("Bruno", "segredo2"), null);
        assertFalse(body(bruno).path("admin").asBoolean());
        String brunoCookie = TestAccounts.sessionCookie(bruno);

        me = get(port, "/api/auth/me", anaCookie);
        assertEquals(200, me.statusCode());
        assertEquals("Ana", body(me).path("name").asString());

        HttpResponse<String> wrong = post(port, "/api/auth/login", credentials("Ana", "errada!"), null);
        assertEquals(401, wrong.statusCode());
        assertEquals("WRONG_CREDENTIALS", body(wrong).path("error").asString());
        assertEquals(401, post(port, "/api/auth/login", credentials("Ninguem", "segredo1"), null).statusCode());
        HttpResponse<String> again = post(port, "/api/auth/login", credentials("ANA", "segredo1"), null);
        assertEquals(200, again.statusCode());
        assertEquals("Ana", body(again).path("name").asString(), "o nome volta como foi cadastrado");

        // salvar exige login; carregar, administrador
        assertEquals(401, post(port, "/api/saves", null, null).statusCode());
        HttpResponse<String> saved = post(port, "/api/saves", null, brunoCookie);
        assertEquals(200, saved.statusCode());
        long id = body(saved).path("id").asLong();
        HttpResponse<String> denied = post(port, "/api/saves/" + id + "/load", null, brunoCookie);
        assertEquals(403, denied.statusCode());
        assertEquals("NOT_ADMIN", body(denied).path("error").asString());
        assertEquals(401, post(port, "/api/saves/" + id + "/load", null, null).statusCode());
        assertEquals(200, post(port, "/api/saves/" + id + "/load", null, anaCookie).statusCode());

        HttpResponse<String> out = post(port, "/api/auth/logout", null, anaCookie);
        assertEquals(204, out.statusCode());
        assertTrue(out.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age=0"));
        assertEquals(401, get(port, "/api/auth/me", anaCookie).statusCode(), "a sessão antiga não vale mais");
        assertEquals(401, get(port, "/api/auth/me", "gauto_session=inventado").statusCode());
    }

    @Test
    @Order(2)
    void webSocketRequiresLoginAndClosesOnLogout() throws Exception {
        TextWebSocketHandler ignore = new TextWebSocketHandler();
        assertThrows(Exception.class, () -> TestAccounts.connect(port, null, ignore));
        assertThrows(Exception.class, () -> TestAccounts.connect(port, "gauto_session=inventado", ignore));

        String cookie = TestAccounts.login(port, "Elisa");
        BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
        CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        WebSocketSession ws = TestAccounts.connect(port, cookie, new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession s, TextMessage m) {
                inbox.add(json.readTree(m.getPayload()));
            }

            @Override
            public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
                closed.complete(status);
            }
        });
        JsonNode welcome = next(inbox, "welcome");
        assertEquals("Elisa", welcome.path("player").path("name").asString());
        JsonNode players = next(inbox, "players");
        assertTrue(players.path("names").toString().contains("Elisa"), players.toString());

        assertEquals(204, post(port, "/api/auth/logout", null, cookie).statusCode());
        assertNotNull(closed.get(5, TimeUnit.SECONDS), "o logout fecha o WebSocket");
        assertFalse(ws.isOpen());
    }

    @Test
    @Order(3)
    void tooManyWrongPasswordsLockTheAccount() throws Exception {
        TestAccounts.login(port, "Fabio");
        for (int i = 0; i < 5; i++) {
            assertEquals(401, post(port, "/api/auth/login", credentials("Fabio", "errada" + i), null).statusCode());
        }
        HttpResponse<String> locked = post(port, "/api/auth/login", credentials("Fabio", TestAccounts.PASSWORD), null);
        assertEquals(429, locked.statusCode());
        assertEquals("LOCKED", body(locked).path("error").asString());
    }

    private static JsonNode next(BlockingQueue<JsonNode> inbox, String type) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            JsonNode m = inbox.poll(100, TimeUnit.MILLISECONDS);
            if (m != null && m.path("type").asString().equals(type)) return m;
        }
        throw new AssertionError("nenhuma mensagem '" + type + "' em 5 s");
    }
}
