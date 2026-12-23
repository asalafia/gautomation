package dev.gautomation.core.validation;

import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Goal;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Material;
import dev.gautomation.core.model.MatterState;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.model.Resource;
import dev.gautomation.core.model.Tech;
import dev.gautomation.core.model.Unlocks;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidatorTest {

    private final Validator validator = new Validator();

    @Test
    void basePackIsValidWithoutWarnings() {
        Path dir = Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("..", "data");
        GameData data = new DataLoader().loadPacks(dir);
        ValidationReport report = validator.validate(data);
        assertEquals(List.of(), report.issues(), () -> String.join("\n", report.issues().stream().map(Issue::toString).toList()));
        assertTrue(data.techs().size() > 20);
    }

    @Test
    void smallValidWorld() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of("minerio", 5), List.of("fornalha"), List.of("placa")))));
        assertEquals(List.of(), r.issues());
    }

    @Test
    void detectsMissingReference() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of("nao_existe"), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of(), List.of("fornalha"), List.of("placa")))));
        assertTrue(has(r, "referencia-inexistente"));
    }

    @Test
    void checksGoals() {
        GameData ok = world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of("minerio", 5), List.of("fornalha"), List.of("placa"))));
        assertTrue(has(validator.validate(withGoal(ok, Map.of("nada", 1))), "referencia-inexistente"));
        assertTrue(has(validator.validate(withGoal(ok, Map.of("minerio", 0))), "quantidade-invalida"));
        assertTrue(has(validator.validate(withGoal(ok, Map.of())), "meta-vazia"));
        assertTrue(has(validator.validate(withGoal(ok, Map.of("placa", 1))), "meta-acima-do-tier"));
        assertEquals(List.of(), validator.validate(withGoal(ok, Map.of("minerio", 1))).issues());
    }

    private static GameData withGoal(GameData d, Map<String, Integer> deliver) {
        return new GameData(d.packs(), d.materials(), d.resources(), d.machines(), d.recipes(), d.techs(),
                Map.of("meta", new Goal("meta", "Meta", 1, deliver, List.of(), null)));
    }

    @Test
    void detectsCycle() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of("fundir"), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of(), List.of("fornalha"), List.of("placa")))));
        assertTrue(has(r, "ciclo"));
    }

    @Test
    void detectsUnpayableResearch() {
        // a pesquisa que libera placas custa placas: nunca pode ser feita
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of("placa", 5), List.of("fornalha"), List.of("placa")))));
        assertTrue(r.hasErrors());
        assertTrue(has(r, "tecnologia-inalcancavel"));
        assertTrue(has(r, "material-inalcancavel"));
    }

    @Test
    void warnsWhenCostDependsOnTechOutsidePrerequisites() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of(), List.of("fornalha"), List.of("placa")),
                // custa placa, mas não requer 'fundir'
                tech("extra", 2, List.of("inicio"), Map.of("placa", 5), List.of(), List.of()))));
        assertFalse(r.hasErrors());
        assertTrue(has(r, "custo-fora-dos-requisitos"));
    }

    private static boolean has(ValidationReport r, String code) {
        return r.issues().stream().anyMatch(i -> i.code().equals(code));
    }

    private static Tech tech(String id, int tier, List<String> requires, Map<String, Integer> cost,
                             List<String> machines, List<String> recipes) {
        return new Tech(id, id, tier, "producao", requires, cost, new Unlocks(machines, recipes, null), null);
    }

    @Test
    void detectsMachineThatCanNeverBePaid() {
        // a fornalha é a única que faz placas e custa placas
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of("minerio", 5), List.of("fornalha"), List.of("placa"))),
                Map.of("placa", 2)));
        assertTrue(has(r, "maquina-impagavel"), r.issues().toString());
        assertTrue(has(r, "material-inalcancavel"), "sem fornalha, a placa nunca sai");
    }

    @Test
    void machinePaidWithCollectedOreIsFine() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of("minerio", 5), List.of("fornalha"), List.of("placa"))),
                Map.of("minerio", 10)));
        assertEquals(List.of(), r.issues());
    }

    @Test
    void rejectsBadBuildCost() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of(), List.of("fornalha"), List.of("placa"))),
                Map.of("nao_existe", 1)));
        assertTrue(has(r, "referencia-inexistente"));
    }

    @Test
    void poweredMachineNeedsSomeGenerator() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("fundir", 1, List.of("inicio"), Map.of(), List.of("fornalha"), List.of("placa"))),
                Map.of(), 100, false));
        assertTrue(has(r, "sem-gerador"), r.issues().toString());
    }

    @Test
    void generatorMustComeBeforeThePoweredMachine() {
        // o gerador vem de uma pesquisa que não é pré-requisito da fornalha elétrica
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("gerar", 1, List.of("inicio"), Map.of(), List.of("gerador"), List.of()),
                tech("fundir", 1, List.of("inicio"), Map.of(), List.of("fornalha"), List.of("placa"))),
                Map.of(), 100, true));
        assertTrue(has(r, "energia-fora-dos-requisitos"), r.issues().toString());
        assertFalse(has(r, "sem-gerador"));
    }

    @Test
    void generatorInThePrerequisitesIsFine() {
        ValidationReport r = validator.validate(world(List.of(
                tech("inicio", 1, List.of(), Map.of(), List.of(), List.of("coletar")),
                tech("gerar", 1, List.of("inicio"), Map.of(), List.of("gerador"), List.of()),
                tech("fundir", 1, List.of("gerar"), Map.of(), List.of("fornalha"), List.of("placa"))),
                Map.of(), 100, true));
        assertEquals(List.of(), r.issues());
    }

    private static GameData world(List<Tech> techs) {
        return world(techs, Map.of());
    }

    /** Mundo mínimo: minério coletado à mão e fundido em placa; a fornalha custa {@code furnaceCost}. */
    private static GameData world(List<Tech> techs, Map<String, Integer> furnaceCost) {
        return world(techs, furnaceCost, 0, false);
    }

    /**
     * Como acima; a fornalha consome {@code furnacePower} kW e, com {@code generator}, há um gerador que
     * queima minério.
     */
    private static GameData world(List<Tech> techs, Map<String, Integer> furnaceCost, double furnacePower,
                                  boolean generator) {
        Map<String, Machine> machines = new LinkedHashMap<>();
        machines.put("maos", new Machine("maos", "Mãos", "producao", 1, List.of("manual"), 1, true, true, 1, 1, null, 0, null, null));
        machines.put("fornalha", new Machine("fornalha", "Fornalha", "producao", 1, List.of("fundicao"), 1, false, false, 2, 2,
                null, 0, furnaceCost, null, furnacePower, 0, 0));
        if (generator) {
            machines.put("gerador", new Machine("gerador", "Gerador", "energia", 1, List.of(), 1, false, false, 1, 1,
                    "generator", 0, null, Map.of("minerio", 5.0), 500, 0, 0));
        }
        Map<String, Tech> t = new LinkedHashMap<>();
        techs.forEach(x -> t.put(x.id(), x));
        return new GameData(List.of(),
                Map.of("minerio", new Material("minerio", "Minério", 1, MatterState.SOLID, false),
                        "placa", new Material("placa", "Placa", 2, MatterState.SOLID, true)),
                Map.of("jazida", new Resource("jazida", "Jazida", "minerio", 1, 0, null)),
                machines,
                Map.of("coletar", new Recipe("coletar", "Coletar", "manual", 1, "jazida", null, Map.of("minerio", 1)),
                        "placa", new Recipe("placa", "Placa", "fundicao", 1, null, Map.of("minerio", 1), Map.of("placa", 1))),
                t);
    }
}
