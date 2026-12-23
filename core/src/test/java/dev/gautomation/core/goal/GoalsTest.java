package dev.gautomation.core.goal;

import dev.gautomation.core.build.WorldEvent;
import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Goal;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoalsTest {

    private static final GameData DATA = new DataLoader().loadPacks(
            Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("..", "data"));

    private static World fresh() {
        return new World(DATA, WorldState.newWorld(7));
    }

    @Test
    void oneGoalPerTier() {
        assertEquals(List.of(1, 2, 3, 4, 5), DATA.goals().values().stream().map(Goal::tier).toList());
    }

    @Test
    void partialDeliveryTakesOnlyWhatIsNeeded() {
        World w = fresh();
        Goal g = w.goals().current();
        assertEquals("base_operacoes", g.id());
        assertEquals(Goals.Problem.NOTHING_TO_DELIVER, w.deliverGoal().problem());

        w.research().store("minerio_ferro", g.deliver().get("minerio_ferro") + 7);
        w.research().store("placa_ferro", 5);
        Goals.Delivery d = w.deliverGoal();
        assertEquals(g.deliver().get("minerio_ferro"), d.count());
        assertNull(d.completed());
        assertEquals(Map.of("minerio_ferro", 7, "placa_ferro", 5), w.research().stock(), "o resto fica no Núcleo");
        assertEquals(1, w.goals().level());
        assertEquals(Goals.Problem.NOTHING_TO_DELIVER, w.deliverGoal().problem(), "o ferro já foi todo entregue");
    }

    @Test
    void completingEveryGoalRaisesTheLevelAndGivesBonuses() {
        World w = fresh();
        List<WorldEvent> events = new ArrayList<>();
        w.setListener(events::add);
        double before = w.research().bonus("backpack_capacity");
        for (int level = 2; level <= 6; level++) {
            Goal g = w.goals().current();
            g.deliver().forEach((k, v) -> w.research().store(k, v));
            assertEquals(g.id(), w.deliverGoal().completed());
            assertEquals(level, w.goals().level());
            assertTrue(events.getLast() instanceof WorldEvent.GoalReached r && r.goal().equals(g.id()));
        }
        assertEquals(before + 0.25, w.research().bonus("backpack_capacity"), 1e-9);
        assertEquals(Map.of(), w.research().stock());
        assertNull(w.goals().current());
        assertEquals(Goals.Problem.ALL_DONE, w.deliverGoal().problem());
    }

    @Test
    void goalsAndBonusesSurviveSave() {
        World w = fresh();
        w.goals().current().deliver().forEach((k, v) -> w.research().store(k, v));
        w.deliverGoal();
        w.research().store("placa_ferro", 30);
        w.deliverGoal();

        World other = new World(DATA, w.snapshot());
        assertEquals(2, other.goals().level());
        assertEquals(Map.of("placa_ferro", 30), other.goals().delivered());
        assertEquals(w.research().bonus("backpack_capacity"), other.research().bonus("backpack_capacity"), 1e-9);
        // concluir uma pesquisa refaz a soma dos bônus sem perder o das metas
        other.tick();
        assertTrue(other.research().completed().contains("coleta_manual"));
        assertEquals(w.research().bonus("backpack_capacity"), other.research().bonus("backpack_capacity"), 1e-9);
    }

    @Test
    void savesFromBeforeGoalsStartAtTheFirst() {
        WorldState s = fresh().snapshot();
        World old = new World(DATA, new WorldState(8, 50, s.seed(), s.buildings(), s.nextBuildingId(), s.states(),
                s.research(), s.avatars(), s.explored()));
        assertEquals(1, old.goals().level());
        assertEquals(WorldState.CURRENT_FORMAT, old.snapshot().formatVersion());
        assertEquals(50, old.snapshot().tick());
    }
}
