package dev.gautomation.server.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * Cadastro, login e logout. O token vai num cookie HttpOnly com SameSite=Strict: o JavaScript da
 * página não o lê, e outros sites não conseguem usá-lo (nem em POST nem no WebSocket).
 * <ul>
 *   <li>{@code POST /api/auth/register} e {@code POST /api/auth/login} com {@code {name, password}}
 *       → {@code {name, admin}} e o cookie; erro → {@code {error, message}}.</li>
 *   <li>{@code POST /api/auth/logout} apaga a sessão e o cookie.</li>
 *   <li>{@code GET /api/auth/me} → o jogador logado, ou 401 com {@code registration} (se dá para criar conta).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record Credentials(String name, String password) {
    }

    public record Me(String name, boolean admin) {
        static Me of(Player p) {
            return new Me(p.name(), p.admin());
        }
    }

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        return auth.fromRequest(request)
                .<ResponseEntity<?>>map(p -> ResponseEntity.ok(Me.of(p)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("error", "NOT_LOGGED_IN", "registration", auth.registrationOpen())));
    }

    @PostMapping("/register")
    public ResponseEntity<Me> register(@RequestBody Credentials c, HttpServletRequest request) {
        return withCookie(auth.register(c.name(), c.password()), request);
    }

    @PostMapping("/login")
    public ResponseEntity<Me> login(@RequestBody Credentials c, HttpServletRequest request) {
        return withCookie(auth.login(c.name(), c.password()), request);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        auth.logout(AuthService.tokenFrom(request));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", 0, request).toString()).build();
    }

    private ResponseEntity<Me> withCookie(AuthService.Login login, HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(login.token(), auth.sessionSeconds(), request).toString())
                .body(Me.of(login.player()));
    }

    private static ResponseCookie cookie(String value, long maxAge, HttpServletRequest request) {
        return ResponseCookie.from(AuthService.COOKIE, value)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    /** Recusas de login e de permissão, em qualquer controller, viram {@code {error, message}}. */
    @RestControllerAdvice
    static class Errors {
        @ExceptionHandler(AuthException.class)
        ResponseEntity<Map<String, String>> handle(AuthException e) {
            return ResponseEntity.status(e.status()).body(Map.of("error", e.code(), "message", e.getMessage()));
        }
    }
}
