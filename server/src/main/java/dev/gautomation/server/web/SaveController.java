package dev.gautomation.server.web;

import dev.gautomation.server.auth.AuthService;
import dev.gautomation.server.auth.Player;
import dev.gautomation.server.persistence.SaveService;
import dev.gautomation.server.persistence.SnapshotInfo;
import dev.gautomation.server.persistence.SnapshotRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Saves do mundo. Listar é livre; salvar exige login; carregar troca o mundo de todos os jogadores,
 * então só administradores podem.
 */
@RestController
@RequestMapping("/api/saves")
public class SaveController {

    private static final Logger log = LoggerFactory.getLogger(SaveController.class);

    private final SaveService saves;
    private final SnapshotRepository repo;
    private final AuthService auth;

    public SaveController(SaveService saves, SnapshotRepository repo, AuthService auth) {
        this.saves = saves;
        this.repo = repo;
        this.auth = auth;
    }

    @GetMapping
    public List<SnapshotInfo> list(@RequestParam(defaultValue = "50") int limit) {
        return repo.list(Math.clamp(limit, 1, 500));
    }

    @PostMapping
    public SnapshotInfo save(HttpServletRequest request) {
        Player p = auth.requirePlayer(request);
        SnapshotInfo info = saves.saveNow();
        log.info("{} salvou o mundo (save #{})", p.name(), info.id());
        return info;
    }

    @PostMapping("/{id}/load")
    public ResponseEntity<SnapshotInfo> load(@PathVariable long id, HttpServletRequest request) {
        Player p = auth.requireAdmin(request);
        log.info("{} carregou o save #{}", p.name(), id);
        return ResponseEntity.of(saves.load(id));
    }
}
