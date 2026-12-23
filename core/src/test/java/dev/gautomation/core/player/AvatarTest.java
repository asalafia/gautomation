package dev.gautomation.core.player;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.build.Rejection;
import dev.gautomation.core.build.WorldEvent;
import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.factory.Status;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.research.ResearchState;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Terrain;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvatarTest {

    static final GameData DATA = new DataLoader().loadPacks(
            Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("..", "data"));
    static final long SEED = 20261218L;
    static final long ANA = 1;

    /** Mundo sem sandbox, com a coleta manual liberada e a Ana dentro. */
    static World fresh() {
        World w = new World(DATA, WorldState.newWorld(SEED));
        w.tick();
        w.join(ANA, "Ana");
        return w;
    }

    /** Mesmo mundo, com toda a pesquisa feita (mas construir ainda custa). */
    static World researched() {
        World w = fresh();
        WorldState s = w.snapshot();
        w.restore(new WorldState(s.formatVersion(), s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(),
                ResearchState.allDone(), s.avatars(), s.explored()));
        return w;
    }

    static void ticks(World w, int n) {
        for (int i = 0; i < n; i++) w.tick();
    }

    static int[] depositTile(World w, String resource) {
        for (int r = 2; r < 200; r++) {
            for (int y = -r; y <= r; y++) {
                for (int x = -r; x <= r; x++) {
                    if (Math.max(Math.abs(x), Math.abs(y)) != r) continue;
                    Chunk c = w.map().chunkAtTile(x, y);
                    int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
                    if (d != Chunk.NO_DEPOSIT && c.deposits().get(d).resource().equals(resource)) return new int[]{x, y};
                }
            }
        }
        throw new AssertionError("sem jazida de " + resource);
    }

    static boolean rock(World w, int x, int y) {
        Chunk c = w.map().chunkAtTile(x, y);
        return c.terrainAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE)) == Terrain.ROCHA;
    }

    @Test
    void joinSpawnsNextToTheCoreAndWalks() {
        World w = fresh();
        AvatarView a = w.avatar(ANA);
        assertTrue(a.online());
        assertTrue(a.nearCore(), "nasce ao lado do Núcleo");
        assertEquals(Avatar.BASE_CAPACITY, a.capacity());

        // um trecho reto sem rocha, para andar 1 segundo para leste
        int[] start = null;
        for (int y = 5; y < 60 && start == null; y++) {
            for (int x = 5; x < 60 && start == null; x++) {
                boolean clear = true;
                for (int i = 0; i < 9; i++) clear &= !rock(w, x + i, y);
                if (clear) start = new int[]{x, y};
            }
        }
        w.avatars().teleport(ANA, start[0] + 0.5, start[1] + 0.5);
        w.move(ANA, 1, 0);
        ticks(w, 20);
        assertEquals(start[0] + 0.5 + Avatar.SPEED, w.avatar(ANA).x(), 1e-6);
        w.move(ANA, 0, 0);
        ticks(w, 5);
        assertEquals(start[0] + 0.5 + Avatar.SPEED, w.avatar(ANA).x(), 1e-6, "parado não anda");

        w.leave(ANA);
        assertFalse(w.avatar(ANA).online());
    }

    @Test
    void collectingNeedsReachTimeAndSpace() {
        World w = fresh();
        int[] iron = depositTile(w, "jazida_ferro");
        w.avatars().teleport(ANA, iron[0] + 20.5, iron[1] + 0.5);
        assertEquals(AvatarProblem.TOO_FAR, w.startCollect(ANA, iron[0], iron[1]));
        assertEquals(AvatarProblem.NOTHING_TO_COLLECT, w.startCollect(ANA, 100_000, 100_000));

        w.avatars().teleport(ANA, iron[0] + 1.5, iron[1] + 0.5);
        assertNull(w.startCollect(ANA, iron[0], iron[1]));
        ticks(w, 39);
        assertEquals(Map.of(), w.avatar(ANA).backpack(), "a coleta leva 2 segundos");
        ticks(w, 1);
        assertEquals(Map.of("minerio_ferro", 1), w.avatar(ANA).backpack());
        ticks(w, 40);
        assertEquals(Map.of("minerio_ferro", 2), w.avatar(ANA).backpack(), "segurando, continua coletando");

        w.avatars().teleport(ANA, iron[0] + 20.5, iron[1] + 0.5);
        ticks(w, 1);
        assertNull(w.avatar(ANA).collecting(), "longe, a coleta para");

        w.avatars().give(ANA, "madeira", 1000);
        assertEquals(Avatar.BASE_CAPACITY, w.avatar(ANA).carried(), "a mochila tem limite");
        w.avatars().teleport(ANA, iron[0] + 1.5, iron[1] + 0.5);
        assertEquals(AvatarProblem.BACKPACK_FULL, w.startCollect(ANA, iron[0], iron[1]));
    }

    @Test
    void depositAndWithdrawOnlyNearTheCore() {
        World w = fresh();
        w.avatars().give(ANA, "minerio_ferro", 30);
        double[] home = {w.avatar(ANA).x(), w.avatar(ANA).y()};
        w.avatars().teleport(ANA, 50.5, 50.5);
        assertEquals(AvatarProblem.FAR_FROM_CORE, w.deposit(ANA).problem());

        w.avatars().teleport(ANA, home[0], home[1]);
        assertEquals(30, w.deposit(ANA).count());
        assertEquals(Map.of(), w.avatar(ANA).backpack());
        assertEquals(30, w.research().stock().get("minerio_ferro"));

        assertEquals(10, w.withdraw(ANA, "minerio_ferro", 10).count());
        assertEquals(Map.of("minerio_ferro", 10), w.avatar(ANA).backpack());
        assertEquals(20, w.research().stock().get("minerio_ferro"));
        assertEquals(AvatarProblem.NOT_IN_CORE, w.withdraw(ANA, "madeira", 1).problem());
    }

    @Test
    void buildingPaysFromTheBackpackWithinReach() {
        World w = researched();
        int[] spot = null;
        for (int y = 8; y < 100 && spot == null; y++) {
            for (int x = 8; x < 100 && spot == null; x++) {
                if (w.buildings().check(w.map(), "bau", x, y, 0).isOk()) spot = new int[]{x, y};
            }
        }
        w.avatars().teleport(ANA, spot[0] + 30.5, spot[1] + 0.5);
        assertEquals(Rejection.OUT_OF_REACH, w.place(ANA, "bau", spot[0], spot[1], 0).rejection());

        w.avatars().teleport(ANA, spot[0] + 3.5, spot[1] + 0.5);
        w.research().store("madeira", 50);   // o Núcleo tem, mas quem paga é a mochila
        assertEquals(Rejection.TOO_EXPENSIVE, w.place(ANA, "bau", spot[0], spot[1], 0).rejection());

        w.avatars().give(ANA, "madeira", 10);
        Building chest = w.place(ANA, "bau", spot[0], spot[1], 0).building();
        assertEquals(Map.of("madeira", 2), w.avatar(ANA).backpack());
        assertEquals(50, w.research().stock().get("madeira"));

        w.avatars().teleport(ANA, spot[0] + 30.5, spot[1] + 0.5);
        assertEquals(Rejection.OUT_OF_REACH, w.remove(ANA, spot[0], spot[1]).rejection());
        w.avatars().teleport(ANA, spot[0] + 3.5, spot[1] + 0.5);
        assertEquals(chest.id(), w.remove(ANA, spot[0], spot[1]).building().id());
        assertEquals(Map.of("madeira", 10), w.avatar(ANA).backpack(), "remover devolve para a mochila");

        w.setUnlockAll(true);
        w.avatars().teleport(ANA, spot[0] + 300.5, spot[1] + 0.5);
        assertTrue(w.place(ANA, "bau", spot[0], spot[1], 0).isOk(), "no sandbox, sem custo nem alcance");
        assertEquals(Map.of("madeira", 10), w.avatar(ANA).backpack());
    }

    @Test
    void minerBurnsFuelBroughtByTheAvatar() {
        World w = researched();
        int[] iron = depositTile(w, "jazida_ferro");
        int[] spot = null;
        for (int dy = -1; dy <= 0 && spot == null; dy++) {
            for (int dx = -1; dx <= 0 && spot == null; dx++) {
                if (w.buildings().check(w.map(), "mineradora", iron[0] + dx, iron[1] + dy, 1).isOk()) {
                    spot = new int[]{iron[0] + dx, iron[1] + dy};
                }
            }
        }
        w.avatars().teleport(ANA, spot[0] + 0.5, spot[1] + 3.5);
        w.avatars().give(ANA, "minerio_ferro", 10);
        w.avatars().give(ANA, "madeira", 5);
        w.avatars().give(ANA, "carvao", 2);
        long id = w.place(ANA, "mineradora", spot[0], spot[1], 1).building().id();
        ticks(w, 5);
        assertEquals(Status.NO_FUEL, w.inspect(id).status());
        assertEquals(List.of("carvao", "madeira"), w.inspect(id).fuelTypes());

        assertEquals(AvatarProblem.NOT_FUEL, w.refuel(ANA, id, "minerio_ferro", 1).problem(), "minério não queima");
        assertEquals(2, w.refuel(ANA, id, "carvao", 5).count());
        assertEquals(Map.of(), w.avatar(ANA).backpack());
        // 2 carvões = 40 s, mais a eficiência de combustível já pesquisada
        double full = w.inspect(id).fuelSeconds();
        assertEquals(40.0 * (1 + w.research().bonus("fuel_efficiency")), full, 0.01);
        assertTrue(w.research().bonus("fuel_efficiency") > 0);
        ticks(w, 60);
        assertEquals(Status.WORKING, w.inspect(id).status());
        assertTrue(w.inspect(id).fuelSeconds() < full, "trabalhando, o combustível acaba");

        assertTrue(w.takeToBackpack(ANA, id).count() > 0, "o minério produzido vai para a mochila");
        assertTrue(w.avatar(ANA).backpack().getOrDefault("minerio_ferro", 0) > 0);
    }

    @Test
    void fogHidesWhatNobodyVisited() {
        World w = fresh();
        List<WorldEvent> events = new ArrayList<>();
        w.setListener(events::add);
        assertTrue(w.isVisible(0, 0));
        assertFalse(w.isVisible(10, 10));

        w.avatars().teleport(ANA, 10 * Chunk.SIZE + 5.5, 10 * Chunk.SIZE + 5.5);
        w.tick();
        assertTrue(w.isVisible(10, 10));
        assertTrue(w.isVisible(12, 8), "raio de 2 chunks");
        assertFalse(w.isVisible(13, 10));
        assertTrue(events.stream().anyMatch(e -> e instanceof WorldEvent.Explored x && x.chunks().length == 2 * 25));

        w.setFog(false);
        assertTrue(w.isVisible(500, -500), "sem névoa, tudo aparece");
    }

    @Test
    void avatarsAndExplorationSurviveSaves() {
        World w = fresh();
        w.avatars().give(ANA, "carvao", 7);
        w.avatars().teleport(ANA, 200.5, 100.5);
        w.tick();
        WorldState s = w.snapshot();

        World other = new World(DATA, WorldState.newWorld(1));
        other.restore(s);
        AvatarView a = other.avatar(ANA);
        assertEquals(200.5, a.x());
        assertEquals(Map.of("carvao", 7), a.backpack());
        assertFalse(a.online(), "ninguém conectado no mundo carregado");
        assertTrue(other.isVisible(Math.floorDiv(200, Chunk.SIZE), Math.floorDiv(100, Chunk.SIZE)));

        // save do formato 6: o entorno das construções aparece
        WorldState v6 = new WorldState(6, 10, SEED, List.of(new Building(1, "bau", 900, 900, 0)), 2, List.of(),
                ResearchState.allDone());
        World old = new World(DATA, v6);
        assertTrue(old.isVisible(Math.floorDiv(900, Chunk.SIZE), Math.floorDiv(900, Chunk.SIZE)));
        assertTrue(old.avatars().views().isEmpty());
    }

    /** Um trecho onde cabe uma máquina {@code machine} 3 tiles a leste de um caminho livre de 7 tiles. */
    static int[] corridor(World w, String machine) {
        for (int y = 6; y < 60; y++) {
            for (int x = 6; x < 60; x++) {
                boolean clear = true;
                for (int i = 0; i < 7; i++) clear &= !rock(w, x + i, y) && w.buildings().at(x + i, y) == null;
                if (clear && w.buildings().check(w.map(), machine, x + 3, y, 0).isOk()) return new int[]{x, y};
            }
        }
        throw new AssertionError("sem lugar");
    }

    @Test
    void machinesBlockTheAvatarButBeltsDoNot() {
        World w = researched();
        int[] c = corridor(w, "fornalha");
        w.avatars().give(ANA, "minerio_ferro", 20);
        w.avatars().give(ANA, "madeira", 20);
        w.avatars().teleport(ANA, c[0] + 0.5, c[1] + 0.5);
        assertTrue(w.place(ANA, "fornalha", c[0] + 3, c[1], 0).isOk());
        w.move(ANA, 1, 0);
        ticks(w, 20);
        assertEquals(c[0] + 3 - Avatar.RADIUS, w.avatar(ANA).x(), 0.11, "para encostado na fornalha");

        assertTrue(w.remove(ANA, c[0] + 3, c[1]).isOk());
        assertTrue(w.place(ANA, "esteira", c[0] + 3, c[1], 1).isOk());
        ticks(w, 10);
        assertTrue(w.avatar(ANA).x() > c[0] + 4, "passa por cima da esteira: " + w.avatar(ANA).x());
    }

    @Test
    void cannotBuildOnTopOfAnAvatarButCanWalkOutOfOne() {
        World w = researched();
        int[] c = corridor(w, "fornalha");
        w.avatars().give(ANA, "minerio_ferro", 20);
        w.avatars().give(ANA, "madeira", 20);
        w.avatars().teleport(ANA, c[0] + 3.5, c[1] + 0.5);
        assertEquals(Rejection.AVATAR_IN_THE_WAY, w.place(ANA, "fornalha", c[0] + 3, c[1], 0).rejection());
        assertTrue(w.place(ANA, "esteira", c[0] + 3, c[1], 0).isOk(), "esteira pode, o personagem passa por cima");
        assertTrue(w.remove(ANA, c[0] + 3, c[1]).isOk());

        // fornalha construída em cima dele (como num save antigo): ele consegue sair
        w.avatars().teleport(ANA, c[0] + 0.5, c[1] + 0.5);
        assertTrue(w.place(ANA, "fornalha", c[0] + 3, c[1], 0).isOk());
        w.avatars().teleport(ANA, c[0] + 3.5, c[1] + 0.5);
        w.move(ANA, -1, 0);
        ticks(w, 20);
        assertTrue(w.avatar(ANA).x() < c[0] + 3 - Avatar.RADIUS, "saiu: " + w.avatar(ANA).x());
    }

    @Test
    void removingGivesBackWhatWasPaidAndWhatWasInside() {
        World w = researched();
        int[] coal = depositTile(w, "jazida_carvao");
        w.avatars().teleport(ANA, coal[0] + 4.5, coal[1] + 0.5);
        w.avatars().give(ANA, "minerio_ferro", 10);
        w.avatars().give(ANA, "madeira", 5);
        w.avatars().give(ANA, "carvao", 7);
        Building miner = w.place(ANA, "mineradora", coal[0], coal[1], 0).building();
        assertEquals(Map.of("minerio_ferro", 10, "madeira", 5), miner.paid());
        assertEquals(7, w.refuel(ANA, miner.id(), "carvao", 7).count());
        assertEquals(Map.of(), w.avatar(ANA).backpack());

        assertTrue(w.remove(ANA, coal[0], coal[1]).isOk());
        Map<String, Integer> back = w.avatar(ANA).backpack();
        assertEquals(10, back.get("minerio_ferro"));
        assertEquals(5, back.get("madeira"));
        assertEquals(7, back.get("carvao"), "o combustível guardado volta");
    }

    @Test
    void sandboxBuildingsGiveNothingBackWhenRemovedLater() {
        World w = researched();
        w.setUnlockAll(true);
        int[] c = corridor(w, "fornalha");
        w.avatars().teleport(ANA, c[0] + 0.5, c[1] + 0.5);
        Building f = w.place(ANA, "fornalha", c[0] + 3, c[1], 0).building();
        assertEquals(Map.of(), f.paid(), "de graça no sandbox");
        w.setUnlockAll(false);
        assertTrue(w.remove(ANA, c[0] + 3, c[1]).isOk());
        assertEquals(Map.of(), w.avatar(ANA).backpack(), "não devolve o que não foi pago");
    }

    @Test
    void oldSaveBuildingsStillGiveBackTheirCost() {
        World w = researched();
        int[] c = corridor(w, "fornalha");
        WorldState s = w.snapshot();
        Building legacy = new Building(s.nextBuildingId(), "fornalha", c[0] + 3, c[1], 0);   // sem paid
        w.restore(new WorldState(s.formatVersion(), s.tick(), s.seed(), List.of(legacy), s.nextBuildingId() + 1,
                s.states(), s.research(), s.avatars(), s.explored()));
        w.avatars().teleport(ANA, c[0] + 0.5, c[1] + 0.5);
        assertTrue(w.remove(ANA, c[0] + 3, c[1]).isOk());
        assertEquals(Map.of("minerio_ferro", 5, "madeira", 5), w.avatar(ANA).backpack());
    }

    @Test
    void oldWorldsKeepTheMapTheyExplored() {
        long key = dev.gautomation.core.player.Exploration.key(9, 9);
        WorldState s = new World(DATA, WorldState.newWorld(SEED)).snapshot();
        assertEquals(List.of(), s.frozen(), "mundo novo: urânio em qualquer lugar");
        World old = new World(DATA, new WorldState(9, 10, SEED, List.of(new Building(1, "bau", 900, 900, 0)), 2, List.of(),
                s.research(), List.of(), List.of(key), s.goals()));
        assertEquals(java.util.Set.of(key), old.map().frozen());
        // continua valendo depois de salvar de novo, mesmo explorando mais
        old.exploration().reveal(20, 20, 1);
        World again = new World(DATA, old.snapshot());
        assertEquals(java.util.Set.of(key), again.map().frozen());

        World ancient = new World(DATA, new WorldState(6, 10, SEED, List.of(new Building(1, "bau", 900, 900, 0)), 2, List.of(),
                s.research(), null, null));
        assertTrue(ancient.map().frozen().contains(dev.gautomation.core.player.Exploration.key(28, 28)),
                "sem névoa no save: vale o entorno das construções");
    }

    static final long BIA = 2;

    /** Uma fornalha da Ana ao alcance da Bia, no sandbox. */
    private static Building anasFurnace(World w) {
        w.setUnlockAll(true);
        w.join(BIA, "Bia");
        for (int y = 5; y < 60; y++) {
            for (int x = 5; x < 60; x++) {
                var r = w.place(ANA, "fornalha", x, y, 0);
                if (r.isOk()) return r.building();
            }
        }
        throw new AssertionError("sem lugar");
    }

    @Test
    void onlyTheOwnerOrTheTrustedMayRemoveAndConfigure() {
        World w = fresh();
        Building b = anasFurnace(w);
        assertEquals(ANA, b.owner());
        String recipe = w.inspect(b.id()).recipeOptions().getFirst();
        var denied = dev.gautomation.core.factory.Factory.RecipeProblem.NOT_OWNER;
        assertEquals(Rejection.NOT_OWNER, w.remove(BIA, b.x(), b.y()).rejection());
        assertEquals(denied, w.setRecipe(BIA, false, b.id(), recipe));
        assertEquals(denied, w.setFilter(BIA, false, b.id(), null));
        assertNull(w.inspect(b.id()).recipe());
        assertNull(w.setRecipe(BIA, true, b.id(), recipe), "administradores podem");

        // a permissão vale só num sentido, e pode ser retirada
        assertTrue(w.avatars().trust(ANA, BIA, true));
        assertNull(w.setRecipe(BIA, false, b.id(), null));
        assertTrue(w.avatars().trust(ANA, BIA, false));
        assertEquals(denied, w.setRecipe(BIA, false, b.id(), recipe));
        assertFalse(w.avatars().trust(ANA, 99, true), "jogador que não existe");
        assertFalse(w.avatars().trust(ANA, ANA, true));

        assertTrue(w.avatars().trustAll(ANA, true));
        assertTrue(w.remove(BIA, b.x(), b.y()).isOk());
    }

    @Test
    void ownersAndPermissionsAreSaved() {
        World w = fresh();
        Building b = anasFurnace(w);
        w.avatars().trust(ANA, BIA, true);
        World copy = new World(DATA, w.snapshot());
        assertEquals(ANA, copy.buildings().get(b.id()).owner());
        assertTrue(copy.avatars().mayEdit(BIA, b));
        assertFalse(copy.avatars().mayEdit(3, b));
        copy.avatars().trust(ANA, BIA, false);
        copy.avatars().trustAll(ANA, true);
        assertTrue(new World(DATA, copy.snapshot()).avatars().mayEdit(3, b));
    }

    @Test
    void buildingsWithoutOwnerBelongToEveryone() {
        World w = fresh();
        Building b = anasFurnace(w);
        WorldState s = w.snapshot();
        World old = new World(DATA, new WorldState(10, s.tick(), s.seed(),
                List.of(new Building(b.id(), b.machine(), b.x(), b.y(), 0)), s.nextBuildingId(), s.states(), s.research(),
                s.avatars(), s.explored(), s.goals(), List.of(7L)));
        assertEquals(java.util.Set.of(7L), old.map().frozen(), "a conversão mantém os chunks congelados");
        old.setUnlockAll(true);
        assertTrue(old.remove(BIA, b.x(), b.y()).isOk());
    }

    @Test
    void transferMovesAllBuildingsOfAPlayer() {
        World w = fresh();
        Building b = anasFurnace(w);
        List<WorldEvent> events = new ArrayList<>();
        w.setListener(events::add);
        assertEquals(-1, w.transferBuildings(ANA, 99L), "quem recebe precisa estar no mundo");
        assertEquals(-1, w.transferBuildings(ANA, ANA));
        assertEquals(0, w.transferBuildings(BIA, ANA));
        assertTrue(events.isEmpty());

        assertEquals(1, w.transferBuildings(ANA, BIA));
        assertEquals(BIA, w.buildings().get(b.id()).owner());
        assertEquals(b.paid(), w.buildings().get(b.id()).paid());
        assertEquals(1, events.size());
        assertEquals(Rejection.NOT_OWNER, w.remove(ANA, b.x(), b.y()).rejection());

        assertEquals(1, w.transferBuildings(BIA, null));
        assertNull(w.buildings().get(b.id()).owner());
        assertTrue(w.remove(ANA, b.x(), b.y()).isOk());
    }
}
