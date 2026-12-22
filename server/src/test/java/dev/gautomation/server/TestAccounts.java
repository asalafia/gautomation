package dev.gautomation.server;

import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeUnit;

/** Contas para os testes: HTTP de verdade, como o navegador faz. */
final class TestAccounts {

    static final String PASSWORD = "senha-de-teste";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private TestAccounts() {
    }

    /** POST com JSON; devolve a resposta inteira. */
    static HttpResponse<String> post(int port, String path, String body, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
        if (cookie != null) b.header("Cookie", cookie);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> get(int port, String path, String cookie) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (cookie != null) b.header("Cookie", cookie);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String credentials(String name, String password) {
        return "{\"name\":\"" + name + "\",\"password\":\"" + password + "\"}";
    }

    /** O cookie de sessão ("gauto_session=...") de uma resposta de login, ou null. */
    static String sessionCookie(HttpResponse<?> r) {
        return r.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("gauto_session="))
                .map(c -> c.substring(0, c.indexOf(';')))
                .findFirst().orElse(null);
    }

    /** Cria a conta (ou entra, se ela já existe) e devolve o cookie de sessão. */
    static String login(int port, String name) throws Exception {
        HttpResponse<String> r = post(port, "/api/auth/register", credentials(name, PASSWORD), null);
        if (r.statusCode() == 409) r = post(port, "/api/auth/login", credentials(name, PASSWORD), null);
        if (r.statusCode() != 200) throw new AssertionError("login de " + name + " falhou: " + r.statusCode() + " " + r.body());
        return sessionCookie(r);
    }

    /** Abre o WebSocket com o cookie de sessão. */
    static WebSocketSession connect(int port, String cookie, WebSocketHandler handler) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (cookie != null) headers.add("Cookie", cookie);
        return new StandardWebSocketClient()
                .execute(handler, headers, URI.create("ws://localhost:" + port + "/ws"))
                .get(5, TimeUnit.SECONDS);
    }
}
