package dev.gautomation.server.config;

import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.server.persistence.SnapshotRepository;
import dev.gautomation.server.persistence.StoredSnapshot;
import dev.gautomation.core.validation.ValidationReport;
import dev.gautomation.core.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Optional;

@Configuration
public class GameConfig {

    private static final Logger log = LoggerFactory.getLogger(GameConfig.class);

    /** Carrega e valida os packs. Com erros nos dados, o servidor não sobe. */
    @Bean
    public GameData gameData(GameProperties props) {
        GameData data = new DataLoader().loadPacks(props.dataPath());
        ValidationReport report = new Validator().validate(data);
        report.warnings().forEach(i -> log.warn("Dados: [{}] {}", i.code(), i.message()));
        report.errors().forEach(i -> log.error("Dados: [{}] {}", i.code(), i.message()));
        if (report.hasErrors()) {
            throw new IllegalStateException(report.errors().size() + " erro(s) nos dados do jogo em "
                    + props.dataPath().toAbsolutePath() + " (detalhes no log acima)");
        }
        log.info("Dados carregados de {}: packs {}, {} materiais, {} máquinas, {} receitas, {} tecnologias, {} aviso(s)",
                props.dataPath().toAbsolutePath(),
                data.packs().stream().map(p -> p.id() + "@" + p.version()).toList(),
                data.materials().size(), data.machines().size(), data.recipes().size(), data.techs().size(),
                report.warnings().size());
        return data;
    }

    /** Continua de onde parou: restaura o snapshot mais recente, se houver. */
    @Bean
    public World world(GameData data, SnapshotRepository snapshots, GameProperties props) {
        Optional<StoredSnapshot> latest = snapshots.latest();
        if (latest.isEmpty()) {
            long seed = props.resolveSeed();
            log.info("Nenhum save encontrado: mundo novo com seed {}", seed);
            World world = new World(data, WorldState.newWorld(seed));
            world.setUnlockAll(props.unlockAll());
            world.setFog(props.fog());
            return world;
        }
        StoredSnapshot s = latest.get();
        String packs = SnapshotRepository.packsOf(data);
        if (!s.info().packs().equals(packs)) {
            log.warn("O save #{} foi feito com os packs [{}]; os carregados agora são [{}]", s.info().id(), s.info().packs(), packs);
        }
        World world = new World(data, s.state());
        world.setUnlockAll(props.unlockAll());
        world.setFog(props.fog());
        if (!props.fog()) log.info("Névoa desligada: o mapa inteiro aparece (gautomation.fog)");
        if (props.unlockAll()) log.info("Modo sandbox: tudo liberado sem pesquisar (gautomation.unlock-all)");
        log.info("Mundo restaurado do snapshot #{} ({}, tick {}, seed {}, {})", s.info().id(), s.info().reason(),
                s.info().tick(), world.map().seed(), s.info().createdAt());
        return world;
    }
}
