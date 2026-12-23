package dev.gautomation.core.sim;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.factory.BuildingState;
import dev.gautomation.core.goal.GoalState;
import dev.gautomation.core.player.AvatarState;
import dev.gautomation.core.research.ResearchState;

import java.util.List;
import java.util.SplittableRandom;

/**
 * Cópia imutável do estado do mundo, usada para salvar e carregar.
 * Tudo o que precisa sobreviver a um reinício entra aqui. O mapa em si não: ele é gerado da seed.
 *
 * @param formatVersion  versão deste formato; ao mudar a estrutura, incremente e trate em {@link #upgrade}
 * @param seed           seed do gerador de mapa
 * @param buildings      máquinas colocadas pelos jogadores
 * @param nextBuildingId próximo id de construção (ids nunca são reaproveitados)
 * @param states         funcionamento das construções: receitas, insumos, itens nas esteiras
 * @param research       pesquisas concluídas e em andamento, e o estoque do Núcleo Central
 * @param avatars        personagens dos jogadores (posição e mochila)
 * @param explored       chunks explorados (névoa), como {@code Exploration.key}; null = calcular (saves antigos)
 * @param goals          metas de entrega cumpridas e em andamento
 * @param frozen         chunks conhecidos antes dos recursos com {@code chance} (urânio), que não os recebem
 */
public record WorldState(int formatVersion, long tick, long seed, List<Building> buildings, long nextBuildingId,
                         List<BuildingState> states, ResearchState research, List<AvatarState> avatars,
                         List<Long> explored, GoalState goals, List<Long> frozen) {

    /**
     * Histórico do formato:
     * <ol>
     *   <li>só o tick;</li>
     *   <li>+ seed do mapa;</li>
     *   <li>+ construções;</li>
     *   <li>+ funcionamento das construções;</li>
     *   <li>+ fluido guardado em tubos e tanques (campos novos em {@link BuildingState}; nada a converter);</li>
     *   <li>+ pesquisa e estoque do Núcleo. Mundos anteriores ficam com tudo pesquisado;</li>
     *   <li>+ personagens e chunks explorados. Mundos anteriores ganham explorado o entorno do Núcleo e das
     *       construções; os personagens nascem quando cada jogador entrar.</li>
     *   <li>+ o que foi pago por cada construção ({@link Building#paid}). Nas anteriores fica null, e remover
     *       devolve o custo atual da máquina, como antes.</li>
     *   <li>+ metas de entrega. Mundos anteriores começam da primeira meta.</li>
     *   <li>+ chunks congelados. Nos mundos anteriores são os já explorados, calculados ao carregar: o mapa deles
     *       não muda, e o urânio aparece no resto.</li>
     *   <li>+ dono das construções e permissões entre jogadores. As construções anteriores não têm dono: são de todos.</li>
     * </ol>
     */
    public static final int CURRENT_FORMAT = 11;

    public WorldState {
        buildings = buildings == null ? List.of() : List.copyOf(buildings);
        if (nextBuildingId < 1) nextBuildingId = 1;
        states = states == null ? List.of() : List.copyOf(states);
        if (research == null) research = ResearchState.empty();
        avatars = avatars == null ? List.of() : List.copyOf(avatars);
        if (explored != null) explored = List.copyOf(explored);
        if (goals == null) goals = GoalState.empty();
        frozen = frozen == null ? List.of() : List.copyOf(frozen);
    }

    public WorldState(int formatVersion, long tick, long seed, List<Building> buildings, long nextBuildingId,
                      List<BuildingState> states, ResearchState research, List<AvatarState> avatars, List<Long> explored,
                      GoalState goals) {
        this(formatVersion, tick, seed, buildings, nextBuildingId, states, research, avatars, explored, goals, null);
    }

    public WorldState(int formatVersion, long tick, long seed, List<Building> buildings, long nextBuildingId,
                      List<BuildingState> states, ResearchState research, List<AvatarState> avatars, List<Long> explored) {
        this(formatVersion, tick, seed, buildings, nextBuildingId, states, research, avatars, explored, null);
    }

    public WorldState(int formatVersion, long tick, long seed, List<Building> buildings, long nextBuildingId,
                      List<BuildingState> states, ResearchState research) {
        this(formatVersion, tick, seed, buildings, nextBuildingId, states, research, null, null);
    }

    public WorldState(int formatVersion, long tick, long seed, List<Building> buildings, long nextBuildingId,
                      List<BuildingState> states) {
        this(formatVersion, tick, seed, buildings, nextBuildingId, states, null);
    }

    public WorldState(int formatVersion, long tick, long seed, List<Building> buildings, long nextBuildingId) {
        this(formatVersion, tick, seed, buildings, nextBuildingId, List.of());
    }

    /** Se o estado é de antes dos recursos com {@code chance}: o que já foi explorado não pode mudar. */
    static boolean predatesExtraResources(WorldState original) {
        return original.formatVersion() < 10;
    }

    /** Estado sem construções. */
    public WorldState(int formatVersion, long tick, long seed) {
        this(formatVersion, tick, seed, List.of(), 1);
    }

    public static WorldState newWorld(long seed) {
        return new WorldState(CURRENT_FORMAT, 0, seed);
    }

    /** Converte um estado salvo em formato antigo para o atual. */
    public static WorldState upgrade(WorldState s) {
        if (s.formatVersion() < 1 || s.formatVersion() > CURRENT_FORMAT) {
            throw new IllegalArgumentException("Formato de save " + s.formatVersion()
                    + " não suportado (atual: " + CURRENT_FORMAT + ")");
        }
        if (s.formatVersion() == 1) {
            // v1 não tinha mapa: o mundo ganha uma seed nova
            s = new WorldState(2, s.tick(), new SplittableRandom().nextLong());
        }
        if (s.formatVersion() == 2) {
            // v2 não tinha construções
            s = new WorldState(3, s.tick(), s.seed());
        }
        if (s.formatVersion() == 3) {
            // v3 não tinha funcionamento: as máquinas começam vazias
            s = new WorldState(4, s.tick(), s.seed(), s.buildings(), s.nextBuildingId());
        }
        if (s.formatVersion() == 4) {
            // v4 não tinha fluidos: os campos novos chegam vazios e os tubos começam secos
            s = new WorldState(5, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states());
        }
        if (s.formatVersion() == 5) {
            // v5 não tinha pesquisa: quem já construiu de tudo continua podendo (e as receitas seguem valendo)
            s = new WorldState(6, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(), ResearchState.allDone());
        }
        if (s.formatVersion() == 6) {
            // v6 não tinha personagens nem névoa: explored null faz o World revelar o que já foi construído
            s = new WorldState(7, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(), s.research(), null, null);
        }
        if (s.formatVersion() == 7) {
            s = new WorldState(8, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(), s.research(),
                    s.avatars(), s.explored());
        }
        if (s.formatVersion() == 8) {
            // v8 não tinha metas: começa da primeira, que pode ser cumprida já com o estoque do Núcleo
            s = new WorldState(9, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(), s.research(),
                    s.avatars(), s.explored());
        }
        if (s.formatVersion() == 9) {
            // os chunks congelados saem da exploração: quem preenche é o World, ao restaurar
            s = new WorldState(10, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(), s.research(),
                    s.avatars(), s.explored(), s.goals());
        }
        if (s.formatVersion() == 10) {
            // v10 não tinha donos: os campos novos chegam vazios
            s = new WorldState(11, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(), s.research(),
                    s.avatars(), s.explored(), s.goals(), s.frozen());
        }
        return s;
    }
}
