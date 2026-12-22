package dev.gautomation.server.persistence;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.server.config.GameProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Salva e carrega o mundo. O snapshot é tirado na thread do tick (estado consistente) e gravado
 * numa thread própria, para o banco nunca atrasar a simulação.
 */
@Service
public class SaveService {

    private static final Logger log = LoggerFactory.getLogger(SaveService.class);

    private final SnapshotRepository repo;
    private final World world;
    private final String packs;
    private final int keepAutoSaves;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "save-writer");
        t.setDaemon(true);
        return t;
    });

    public SaveService(SnapshotRepository repo, World world, GameData data, GameProperties props) {
        this.repo = repo;
        this.world = world;
        this.packs = SnapshotRepository.packsOf(data);
        this.keepAutoSaves = props.keepAutoSaves();
    }

    /** Grava em segundo plano um snapshot já tirado. Chamado pela thread do tick. */
    public void saveAsync(WorldState state, String reason) {
        writer.execute(() -> {
            try {
                persist(state, reason);
            } catch (RuntimeException e) {
                log.error("Falha ao salvar snapshot do tick {}", state.tick(), e);
            }
        });
    }

    /** Pede um snapshot ao loop e espera a gravação terminar. */
    public SnapshotInfo saveNow() {
        CompletableFuture<SnapshotInfo> result = new CompletableFuture<>();
        world.enqueue(w -> {
            WorldState state = w.snapshot();
            writer.execute(() -> {
                try {
                    result.complete(persist(state, "manual"));
                } catch (RuntimeException e) {
                    result.completeExceptionally(e);
                }
            });
        });
        try {
            return result.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrompido ao salvar", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Falha ao salvar: " + e.getCause().getMessage(), e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("O loop de simulação não respondeu em 10 s", e);
        }
    }

    /** Agenda a troca do estado do mundo por um snapshot salvo. Vazio se o id não existir. */
    public Optional<SnapshotInfo> load(long id) {
        return repo.find(id).map(s -> {
            warnIfPacksDiffer(s.info());
            world.enqueue(w -> {
                w.restore(s.state());
                log.info("Mundo carregado do snapshot #{} (tick {})", s.info().id(), s.info().tick());
            });
            return s.info();
        });
    }

    /** Termina as gravações pendentes e grava o estado final. Chamar com o loop já parado. */
    public void shutdown(WorldState finalState) {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
                log.warn("Gravações pendentes não terminaram em 10 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        SnapshotInfo info = persist(finalState, "shutdown");
        log.info("Mundo salvo ao desligar: snapshot #{} (tick {})", info.id(), info.tick());
    }

    public void warnIfPacksDiffer(SnapshotInfo info) {
        if (!info.packs().equals(packs)) {
            log.warn("Snapshot #{} foi salvo com os packs [{}]; os carregados agora são [{}]",
                    info.id(), info.packs(), packs);
        }
    }

    private SnapshotInfo persist(WorldState state, String reason) {
        SnapshotInfo info = repo.insert(state, reason, packs);
        if ("auto".equals(reason)) repo.pruneAuto(keepAutoSaves);
        log.debug("Snapshot #{} salvo ({}, tick {})", info.id(), reason, info.tick());
        return info;
    }
}
