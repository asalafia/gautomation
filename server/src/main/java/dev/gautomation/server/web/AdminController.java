package dev.gautomation.server.web;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.player.Person;
import dev.gautomation.core.sim.World;
import dev.gautomation.server.auth.AccountInfo;
import dev.gautomation.server.auth.AuthException;
import dev.gautomation.server.auth.AuthService;
import dev.gautomation.server.auth.Player;
import dev.gautomation.server.ws.GameSocketHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/** Ferramentas de administração: contas e a posse das construções. Tudo aqui exige um administrador. */
@RestController
@RequestMapping("/api/admin/players")
public class AdminController {

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);
    private static final long TIMEOUT_SECONDS = 5;

    /**
     * @param inWorld   se já entrou neste mundo (só assim pode receber construções)
     * @param buildings quantas construções são dele
     */
    public record PlayerRow(long id, String name, boolean admin, boolean blocked, OffsetDateTime createdAt,
                            OffsetDateTime lastLoginAt, boolean online, boolean inWorld, int buildings) {
    }

    public record Switch(Boolean on) {
    }

    /** @param to id de quem recebe; null = as construções passam a ser de todos */
    public record Transfer(Long to) {
    }

    public record Transferred(int count) {
    }

    private record Owned(Set<Long> people, Map<Long, Integer> count) {
    }

    private final AuthService auth;
    private final World world;
    private final GameSocketHandler sockets;

    public AdminController(AuthService auth, World world, GameSocketHandler sockets) {
        this.auth = auth;
        this.world = world;
        this.sockets = sockets;
    }

    @GetMapping
    public List<PlayerRow> list(HttpServletRequest request) {
        auth.requireAdmin(request);
        Owned owned = inWorld(w -> {
            Set<Long> people = new HashSet<>();
            for (Person p : w.avatars().people()) people.add(p.id());
            Map<Long, Integer> count = new HashMap<>();
            for (Building b : w.buildings().all()) if (b.owner() != null) count.merge(b.owner(), 1, Integer::sum);
            return new Owned(people, count);
        });
        Set<Long> online = sockets.onlineIds();
        return auth.accounts().stream().map((AccountInfo a) -> new PlayerRow(a.id(), a.name(), a.admin(), a.blocked(),
                a.createdAt(), a.lastLoginAt(), online.contains(a.id()), owned.people().contains(a.id()),
                owned.count().getOrDefault(a.id(), 0))).toList();
    }

    @PostMapping("/{id}/admin")
    public void admin(@PathVariable long id, @RequestBody Switch s, HttpServletRequest request) {
        auth.setAdmin(auth.requireAdmin(request), id, value(s));
    }

    @PostMapping("/{id}/blocked")
    public void blocked(@PathVariable long id, @RequestBody Switch s, HttpServletRequest request) {
        auth.setBlocked(auth.requireAdmin(request), id, value(s));
    }

    @PostMapping("/{id}/kick")
    public void kick(@PathVariable long id, HttpServletRequest request) {
        auth.kick(auth.requireAdmin(request), id);
    }

    @PostMapping("/{id}/transfer")
    public Transferred transfer(@PathVariable long id, @RequestBody Transfer t, HttpServletRequest request) {
        Player actor = auth.requireAdmin(request);
        AccountInfo from = auth.account(id);
        String to = t.to() == null ? "todos" : auth.account(t.to()).name();
        int n = inWorld(w -> w.transferBuildings(id, t.to()));
        if (n < 0) {
            throw new AuthException(HttpStatus.CONFLICT, "BAD_TARGET", "Escolha outro jogador que já tenha entrado neste mundo");
        }
        log.info("{} passou {} construções de {} para {}", actor.name(), n, from.name(), to);
        return new Transferred(n);
    }

    private static boolean value(Switch s) {
        if (s.on() == null) throw new AuthException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Falta o campo 'on'");
        return s.on();
    }

    /** Roda na thread do tick e espera o resultado. */
    private <T> T inWorld(Function<World, T> f) {
        try {
            return world.call(f).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "O loop do jogo não respondeu");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Interrompido");
        }
    }
}
