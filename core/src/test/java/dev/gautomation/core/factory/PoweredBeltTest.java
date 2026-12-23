package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.research.ResearchState;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static dev.gautomation.core.factory.FactoryTest.DATA;
import static dev.gautomation.core.factory.FactoryTest.Piece;
import static dev.gautomation.core.factory.FactoryTest.placeLayout;
import static dev.gautomation.core.factory.FactoryTest.run;
import static dev.gautomation.core.factory.PowerTest.entity;
import static dev.gautomation.core.factory.PowerTest.powered;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Esteiras energizadas: mais rápidas com a sobra dos geradores, iguais às de sempre sem ela. */
class PoweredBeltTest {

    static final int LENGTH = 20;

    /**
     * Uma linha de esteiras para leste com um baú no fim, postes ao longo dela e uma usina de fusão.
     * Índices: 0..19 esteiras, 20 baú, 21 usina, 22.. postes.
     */
    private static List<Building> line(World w, String belt, boolean backwards) {
        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < LENGTH; i++) pieces.add(new Piece(belt, backwards ? LENGTH - 1 - i : i, 0, 1));
        pieces.add(new Piece("bau", LENGTH, 0, 0));
        pieces.add(new Piece("usina_fusao", 0, 2, 0));
        for (int x = 0; x <= LENGTH; x += 5) pieces.add(new Piece("poste", x, 1, 0));
        return placeLayout(w, 64, pieces.toArray(Piece[]::new));
    }

    /** Ticks que um item leva da entrada ao baú. */
    private static int travel(World w, Belt first, Storage chest) {
        assertTrue(first.insert("placa_ferro", null));
        int before = chest.total();
        for (int t = 1; t < 2000; t++) {
            w.tick();
            if (chest.total() > before) return t;
        }
        throw new AssertionError("o item não chegou");
    }

    @ParameterizedTest
    @CsvSource({"esteira,0.25", "esteira_2,0.5", "esteira_3,0.5", "esteira_expressa,0.75"})
    void powerSpeedsUpTheTrip(String belt, double boost) {
        for (boolean backwards : new boolean[]{false, true}) {
            World w = powered();
            List<Building> b = line(w, belt, backwards);
            Belt first = entity(w, b.get(backwards ? LENGTH - 1 : 0), Belt.class);
            Storage chest = entity(w, b.get(LENGTH), Storage.class);
            double speed = first.speedPerTick();
            int normal = travel(w, first, chest);
            assertEquals(LENGTH / speed, normal, 2, belt + ": a viagem segue a velocidade");

            w.factory().refuel(b.get(LENGTH + 1).id(), "nucleo_fusao", 1);
            run(w, 0.2);
            assertEquals(speed * (1 + boost), first.speedPerTick(), 1e-9);
            int fast = travel(w, first, chest);
            assertEquals(LENGTH / (speed * (1 + boost)), fast, 2, belt + ": com energia, sem depender da ordem de construção");
        }
    }

    /** Itens por segundo que uma linha sempre cheia entrega, sem nenhum bônus de pesquisa. */
    private static double throughput(String belt, boolean power) {
        World w = powered();
        List<Building> b = line(w, belt, false);
        WorldState s = w.snapshot();
        w.restore(new WorldState(s.formatVersion(), s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(),
                new ResearchState(List.of("coleta_manual"), null, null, null), s.avatars(), s.explored()));
        Belt first = entity(w, b.getFirst(), Belt.class);
        Storage chest = entity(w, b.get(LENGTH), Storage.class);
        if (power) w.factory().refuel(b.get(LENGTH + 1).id(), "nucleo_fusao", 1);
        int warmup = 15 * Factory.TICKS_PER_SECOND, ticks = 20 * Factory.TICKS_PER_SECOND, delivered = 0;
        for (int i = 0; i < warmup + ticks; i++) {
            first.insert("placa_ferro", null);
            w.tick();
            if (i >= warmup) delivered += chest.total();
            chest.contents().clear();
            chest.recount();
        }
        return delivered * (double) Factory.TICKS_PER_SECOND / ticks;
    }

    @ParameterizedTest
    @CsvSource({"esteira,0.25", "esteira_2,0.5"})
    void powerCarriesMoreItems(String belt, double boost) {
        double normal = throughput(belt, false), fast = throughput(belt, true);
        assertTrue(fast >= normal * (1 + boost) * 0.9, belt + ": de " + normal + " para " + fast + " itens/s");
    }

    @ParameterizedTest
    @CsvSource({"esteira", "esteira_expressa"})
    void nothingIsLostWhenBeltsAreFull(String belt) {
        World w = powered();
        List<Building> b = line(w, belt, false);
        Belt first = entity(w, b.getFirst(), Belt.class);
        Storage chest = entity(w, b.get(LENGTH), Storage.class);
        w.factory().refuel(b.get(LENGTH + 1).id(), "nucleo_fusao", 1);
        int put = 0;
        for (int i = 0; i < 600; i++) {
            if (first.insert("placa_ferro", null)) put++;
            w.tick();
            for (int k = 0; k < LENGTH; k++) {
                List<BeltItem> items = entity(w, b.get(k), Belt.class).items();
                for (int j = 1; j < items.size(); j++) {
                    assertTrue(items.get(j - 1).pos() - items.get(j).pos() >= Belt.SPACING - 1e-9, "itens sobrepostos");
                }
            }
        }
        int onBelts = 0;
        for (int k = 0; k < LENGTH; k++) onBelts += entity(w, b.get(k), Belt.class).items().size();
        assertEquals(put, onBelts + chest.total());
    }

    @Test
    void beltsOnlyGetWhatMachinesLeave() {
        World w = powered();
        List<Building> b = line(w, "esteira", false);
        Belt first = entity(w, b.getFirst(), Belt.class);
        Generator plant = entity(w, b.get(LENGTH + 1), Generator.class);
        w.factory().refuel(plant.id(), "nucleo_fusao", 1);
        Power p = w.factory().power();
        PowerNetwork n = p.of(first);
        assertEquals(LENGTH, n.belts);
        assertEquals(0, n.consumers.size(), "esteiras não contam como máquinas");

        run(w, 0.2);
        assertEquals(0, plant.load(), 1e-12, "vazias, não gastam");
        first.insert("placa_ferro", null);
        run(w, 0.1);
        assertEquals(DATA.machines().get("esteira").power(), n.beltKw, 1e-9);

        // as máquinas pedem tudo o que os fios levam: as esteiras voltam à velocidade normal, sem tirar nada delas
        for (int i = 0; i < 3; i++) {
            p.draw(first, 5000);
            w.tick();
        }
        assertEquals(1.0, n.satisfaction, 1e-9);
        assertEquals(0, first.powered(), 1e-9);
        assertEquals(0, n.beltKw, 1e-9);
    }

    @Test
    void beltsDoNotDrainAccumulators() {
        World w = powered();
        List<Building> b = placeLayout(w, 64, new Piece("esteira", 0, 0, 1), new Piece("poste", 0, 1, 0), new Piece("acumulador", 1, 1, 0));
        Belt belt = entity(w, b.getFirst(), Belt.class);
        Accumulator acc = entity(w, b.get(2), Accumulator.class);
        acc.apply(1000.0 * Factory.TICKS_PER_SECOND);
        belt.insert("placa_ferro", null);
        run(w, 1);
        assertEquals(1000, acc.stored(), 1e-9);
        assertEquals(0, belt.powered(), 1e-9);
    }
}
