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
import java.util.List;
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

    /** Um administrador encerrou todas as sessões do jogador; {@code reason} é "kicked" ou "blocked". */
    public record Expelled(long playerId, String reason) {
    }

    /** O jogador virou administrador ou deixou de ser. */
    public record RoleChanged(long playerId, boolean admin) {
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
        if (acc.get().blocked()) {   // só depois da senha certa: não revela a estranhos quem está bloqueado
            throw new AuthException(HttpStatus.FORBIDDEN, "BLOCKED", "Um administrador bloqueou esta conta");
        }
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

    /** O mesmo que {@link #resolve}, para quem já tem o hash do token (conexões abertas). */
    public Optional<Player> resolveHash(String tokenHash) {
        return repo.findBySession(tokenHash);
    }

    // ---------- administração ----------
    // synchronized: as conferências (sobra um administrador?) e a mudança valem juntas

    public List<AccountInfo> accounts() {
        return repo.list();
    }

    /** Promove ou rebaixa. O último administrador não pode ser rebaixado, nem uma conta bloqueada promovida. */
    public synchronized void setAdmin(Player actor, long id, boolean on) {
        AccountInfo a = account(id);
        if (a.admin() == on) return;
        if (on && a.blocked()) throw conflict("IS_BLOCKED", "Desbloqueie a conta antes de torná-la administradora");
        if (!on && repo.countAdmins() <= 1) throw conflict("LAST_ADMIN", "O servidor precisa de pelo menos um administrador");
        repo.setAdmin(id, on);
        log.info("{} {} {}", actor.name(), on ? "tornou administrador(a):" : "tirou da administração:", a.name());
        events.publishEvent(new RoleChanged(id, on));
    }

    /** Bloqueia (e desconecta) ou desbloqueia. Administradores precisam ser rebaixados antes. */
    public synchronized void setBlocked(Player actor, long id, boolean on) {
        AccountInfo a = account(id);
        if (on) notSelf(actor, id);
        if (on && a.admin()) throw conflict("IS_ADMIN", "Tire a conta da administração antes de bloqueá-la");
        if (a.blocked() == on) return;
        repo.setBlocked(id, on);
        log.info("{} {} {}", actor.name(), on ? "bloqueou" : "desbloqueou", a.name());
        if (on) expel(id, "blocked");
    }

    /** Encerra todas as sessões do jogador; ele pode entrar de novo com a senha. */
    public synchronized void kick(Player actor, long id) {
        AccountInfo a = account(id);
        notSelf(actor, id);
        log.info("{} expulsou {}", actor.name(), a.name());
        expel(id, "kicked");
    }

    private void expel(long id, String reason) {
        repo.deleteSessionsOf(id);
        events.publishEvent(new Expelled(id, reason));
    }

    /** A conta, ou 404. */
    public AccountInfo account(long id) {
        return repo.find(id).orElseThrow(() ->
                new AuthException(HttpStatus.NOT_FOUND, "UNKNOWN_PLAYER", "Essa conta não existe"));
    }

    private static void notSelf(Player actor, long id) {
        if (actor.id() == id) throw conflict("SELF", "Você não pode fazer isso com a própria conta");
    }

    private static AuthException conflict(String code, String message) {
        return new AuthException(HttpStatus.CONFLICT, code, message);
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
