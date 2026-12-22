package dev.gautomation.server.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Contas e sessões. O login devolve um token aleatório que vai num cookie HttpOnly; o banco guarda
 * só o hash dele. As sessões ficam no banco, então sobrevivem a reinícios do servidor.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    public static final String COOKIE = "gauto_session";
    /** Letras (com acento), dígitos, _ e -, de 3 a 20. */
    static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_-]{3,20}");
    static final int MIN_PASSWORD = 6;
    static final int MAX_PASSWORD = 200;
    /** Erros de senha seguidos que bloqueiam o login de uma conta por {@link #LOCK_SECONDS}. */
    static final int MAX_FAILURES = 5;
    static final long LOCK_SECONDS = 60;

    /** Avisado ao sair, para o WebSocket derrubar as conexões daquela sessão. */
    public record LoggedOut(String tokenHash) {
    }

    /** Login bem-sucedido: o jogador e o token para o cookie. */
    public record Login(Player player, String token) {
    }

    private record Failures(int count, long lockedUntilNanos) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final PlayerRepository repo;
    private final AuthProperties props;
    private final ApplicationEventPublisher events;
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();

    public AuthService(PlayerRepository repo, AuthProperties props, ApplicationEventPublisher events) {
        this.repo = repo;
        this.props = props;
        this.events = events;
    }

    public boolean registrationOpen() {
        return props.allowRegistration();
    }

    public int sessionSeconds() {
        return Math.max(1, props.sessionDays()) * 86_400;
    }

    /** Cria a conta e já entra. A primeira conta do servidor vira administradora. */
    public Login register(String name, String password) {
        if (!props.allowRegistration()) {
            throw new AuthException(HttpStatus.FORBIDDEN, "REGISTRATION_CLOSED", "O cadastro de contas está fechado neste servidor");
        }
        name = name == null ? "" : name.strip();
        if (!NAME.matcher(name).matches()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "BAD_NAME",
                    "O nome deve ter de 3 a 20 letras, números, _ ou -");
        }
        checkPasswordShape(password);
        String key = key(name);
        String hash = PasswordHasher.hash(password);
        Player p;
        synchronized (this) {   // a contagem e a inserção juntas: só uma primeira conta vira admin
            if (repo.exists(key)) throw nameTaken();
            try {
                p = repo.insert(name, key, hash, repo.count() == 0);
            } catch (DuplicateKeyException e) {
                throw nameTaken();
            }
        }
        log.info("Conta criada: {}{}", p.name(), p.admin() ? " (administradora)" : "");
        return new Login(p, openSession(p));
    }

    public Login login(String name, String password) {
        String key = key(name == null ? "" : name.strip());
        Failures f = failures.get(key);
        if (f != null && f.lockedUntilNanos() - System.nanoTime() > 0) {
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "LOCKED",
                    "Senha errada vezes demais. Espere um minuto e tente de novo");
        }
        String pw = password == null ? "" : password;
        if (pw.length() > MAX_PASSWORD) throw wrongCredentials();
        Optional<PlayerRepository.Account> acc = repo.findAccount(key);
        if (acc.isEmpty()) {
            PasswordHasher.burn(pw);
            throw wrongCredentials();
        }
        if (!PasswordHasher.matches(pw, acc.get().passwordHash())) {
            failures.compute(key, (k, old) -> {
                int n = (old == null ? 0 : old.count()) + 1;
                return n >= MAX_FAILURES
                        ? new Failures(0, System.nanoTime() + LOCK_SECONDS * 1_000_000_000L)
                        : new Failures(n, 0);
            });
            throw wrongCredentials();
        }
        failures.remove(key);
        Player p = acc.get().player();
        repo.touchLogin(p.id());
        repo.deleteExpiredSessions();
        return new Login(p, openSession(p));
    }

    public void logout(String token) {
        if (token == null) return;
        String h = hashToken(token);
        repo.deleteSession(h);
        events.publishEvent(new LoggedOut(h));
    }

    /** O jogador dono do token, se a sessão existe e não venceu. */
    public Optional<Player> resolve(String token) {
        if (token == null || token.isEmpty() || token.length() > 100) return Optional.empty();
        return repo.findBySession(hashToken(token));
    }

    public Optional<Player> fromRequest(HttpServletRequest request) {
        return resolve(tokenFrom(request));
    }

    /** Para endpoints que exigem login: o jogador, ou 401. */
    public Player requirePlayer(HttpServletRequest request) {
        return fromRequest(request).orElseThrow(() ->
                new AuthException(HttpStatus.UNAUTHORIZED, "NOT_LOGGED_IN", "Entre com sua conta primeiro"));
    }

    /** Para ações que mexem no mundo de todos: o jogador administrador, ou 401/403. */
    public Player requireAdmin(HttpServletRequest request) {
        Player p = requirePlayer(request);
        if (!p.admin()) {
            throw new AuthException(HttpStatus.FORBIDDEN, "NOT_ADMIN", "Só um administrador pode fazer isso");
        }
        return p;
    }

    public static String tokenFrom(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) if (COOKIE.equals(c.getName())) return c.getValue();
        return null;
    }

    public static String hashToken(String token) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String openSession(Player p) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        repo.insertSession(hashToken(token), p.id(), OffsetDateTime.now().plusSeconds(sessionSeconds()));
        return token;
    }

    private static void checkPasswordShape(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "BAD_PASSWORD",
                    "A senha deve ter pelo menos " + MIN_PASSWORD + " caracteres");
        }
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static AuthException nameTaken() {
        return new AuthException(HttpStatus.CONFLICT, "NAME_TAKEN", "Já existe um jogador com esse nome");
    }

    private static AuthException wrongCredentials() {
        return new AuthException(HttpStatus.UNAUTHORIZED, "WRONG_CREDENTIALS", "Nome ou senha incorretos");
    }
}
