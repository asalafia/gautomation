package dev.gautomation.server.ws;

import dev.gautomation.server.auth.AuthService;
import dev.gautomation.server.auth.Player;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.Optional;

/**
 * Só abre o WebSocket para quem tem login: lê o cookie da sessão no handshake e guarda o jogador
 * nos atributos da conexão ({@link #PLAYER}, {@link #TOKEN_HASH}). Sem login, responde 401.
 */
@Component
public class AuthHandshakeInterceptor implements HandshakeInterceptor {

    public static final String PLAYER = "player";
    public static final String TOKEN_HASH = "tokenHash";

    private final AuthService auth;

    public AuthHandshakeInterceptor(AuthService auth) {
        this.auth = auth;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (request instanceof ServletServerHttpRequest servlet) {
            String token = AuthService.tokenFrom(servlet.getServletRequest());
            Optional<Player> p = auth.resolve(token);
            if (p.isPresent()) {
                attributes.put(PLAYER, p.get());
                attributes.put(TOKEN_HASH, AuthService.hashToken(token));
                return true;
            }
        }
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}
