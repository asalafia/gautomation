package dev.gautomation.core.validation;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Goal;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Material;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.model.Resource;
import dev.gautomation.core.model.Tech;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Verifica a consistência dos dados do jogo depois de juntar os packs.
 * <p>
 * Erros (o jogo não é jogável):
 * <ul>
 *   <li>referência a id inexistente;</li>
 *   <li>receita cuja categoria nenhuma máquina executa;</li>
 *   <li>pré-requisitos circulares;</li>
 *   <li>tecnologia que nunca pode ser pesquisada, ou material que nunca pode ser obtido;</li>
 *   <li>máquina cujo custo de construção nunca pode ser pago.</li>
 * </ul>
 * Avisos (provável problema de design):
 * <ul>
 *   <li>custo de pesquisa que só é produzível com tecnologias fora dos pré-requisitos;</li>
 *   <li>custo de construção que só é produzível com tecnologias fora das que liberam a máquina;</li>
 *   <li>receita liberada antes de qualquer máquina que a execute;</li>
 *   <li>material, máquina, receita ou recurso sem uso;</li>
 *   <li>meta que pede material de tier maior que o dela;</li>
 *   <li>tier de tecnologia menor que o de seus pré-requisitos.</li>
 * </ul>
 */
public final class Validator {

    public ValidationReport validate(GameData data) {
        return new Run(data).execute();
    }

    private static final class Run {
        final GameData d;
        final List<Issue> issues = new ArrayList<>();

        Run(GameData d) {
            this.d = d;
        }

        ValidationReport execute() {
            checkReferences();
            checkCycles();
            // as verificações seguintes percorrem o grafo e assumem referências válidas e sem ciclos
            if (issues.stream().noneMatch(i -> i.severity() == Severity.ERROR)) {
                checkReachability();
                checkCostsWithinPrerequisites();
                checkBuildCosts();
                checkPower();
                checkRecipesHaveMachines();
                checkUnused();
                checkTiers();
            }
            return new ValidationReport(issues);
        }

        // ---------- referências ----------

        void checkReferences() {
            for (Resource r : d.resources().values()) {
                ref("recurso", r.id(), "material", r.material(), d.materials());
            }
            Set<String> categories = new HashSet<>();
            d.machines().values().forEach(m -> categories.addAll(m.categories()));

            for (Recipe r : d.recipes().values()) {
                if (r.category() == null || !categories.contains(r.category())) {
                    issues.add(Issue.error("categoria-sem-maquina", "Receita '" + r.id() + "': nenhuma máquina executa a categoria '" + r.category() + "'"));
                }
                if (r.outputs().isEmpty()) {
                    issues.add(Issue.error("receita-sem-saida", "Receita '" + r.id() + "' não tem saídas"));
                }
                if (r.resource() != null) ref("receita", r.id(), "recurso", r.resource(), d.resources());
                r.inputs().keySet().forEach(m -> ref("receita", r.id(), "material de entrada", m, d.materials()));
                r.outputs().keySet().forEach(m -> ref("receita", r.id(), "material de saída", m, d.materials()));
                positive("receita", r.id(), r.inputs());
                positive("receita", r.id(), r.outputs());
            }
            for (Machine m : d.machines().values()) {
                if (m.width() < 1 || m.height() < 1 || m.width() > Machine.MAX_SIZE || m.height() > Machine.MAX_SIZE) {
                    issues.add(Issue.error("tamanho-invalido", "Máquina '" + m.id() + "': tamanho " + m.width() + "x" + m.height()
                            + " fora de 1.." + Machine.MAX_SIZE));
                }
                if (m.role() != null && !Machine.ROLES.contains(m.role())) {
                    issues.add(Issue.error("papel-invalido", "Máquina '" + m.id() + "': papel '" + m.role()
                            + "' desconhecido (use " + Machine.ROLES + ")"));
                }
                m.cost().keySet().forEach(x -> ref("máquina", m.id(), "material de custo", x, d.materials()));
                m.fuel().forEach((x, secs) -> {
                    ref("máquina", m.id(), "combustível", x, d.materials());
                    if (secs == null || secs <= 0) {
                        issues.add(Issue.error("quantidade-invalida", "máquina '" + m.id() + "': segundos do combustível '" + x + "' devem ser > 0"));
                    }
                    var mat = d.materials().get(x);
                    if (mat != null && mat.state() != dev.gautomation.core.model.MatterState.SOLID && !m.isGenerator()) {
                        issues.add(Issue.error("combustivel-nao-solido", "Máquina '" + m.id() + "': o combustível '" + x + "' precisa ser sólido"));
                    }
                });
                positive("máquina", m.id(), m.cost());
                m.waste().forEach((x, product) -> {
                    ref("máquina", m.id(), "resto de combustível", product, d.materials());
                    if (!m.fuel().containsKey(x)) {
                        issues.add(Issue.error("resto-sem-combustivel", "Máquina '" + m.id() + "': waste de '" + x + "', que ela não queima"));
                    }
                });
                m.coolant().forEach((x, rate) -> {
                    ref("máquina", m.id(), "resfriamento", x, d.materials());
                    var mat = d.materials().get(x);
                    if (rate == null || rate <= 0 || m.fuel().containsKey(x)
                            || (mat != null && mat.state() == dev.gautomation.core.model.MatterState.SOLID)) {
                        issues.add(Issue.error("resfriamento-invalido", "Máquina '" + m.id() + "': o resfriamento '" + x
                                + "' precisa ser um fluido que ela não queima, com vazão > 0"));
                    }
                });
                if (m.virtual() && !m.cost().isEmpty()) {
                    issues.add(Issue.warning("custo-de-maquina-virtual", "Máquina '" + m.id() + "' não é construída no mapa; o custo dela é ignorado"));
                }
                if (m.isGenerator() && (m.power() <= 0 || m.fuel().isEmpty())) {
                    issues.add(Issue.error("gerador-invalido", "Gerador '" + m.id() + "' precisa de power > 0 e de fuel"));
                }
                if ((m.isPole() || m.isHighVoltage() || m.isMicrowave()) && (m.wire() <= 0 || m.supply() < 0 || m.limit() < 0 || m.loss() < 0 || m.loss() >= 1)) {
                    issues.add(Issue.error("poste-invalido", "Poste, torre ou subestação '" + m.id() + "' precisa de wire > 0, supply >= 0, limit >= 0 e loss entre 0 e 1"));
                }
                if (m.isAccumulator() && (m.power() <= 0 || m.capacity() <= 0)) {
                    issues.add(Issue.error("acumulador-invalido", "Acumulador '" + m.id() + "' precisa de power > 0 e capacity > 0 (kJ)"));
                }
                if (m.power() > 0 && m.role() != null && !m.isGenerator() && !m.isAccumulator() && !m.isBoostable()) {
                    issues.add(Issue.warning("energia-ignorada", "Máquina '" + m.id() + "': só produtoras usam energia; o power dela é ignorado"));
                }
                if (m.boost() < 0 || (m.boost() > 0 && !m.isBoostable())) {
                    issues.add(Issue.warning("boost-ignorado", "Máquina '" + m.id() + "': boost só vale em esteiras com power > 0"));
                }
                if (m.role() != null && java.util.Set.of("storage", "pipe", "tank").contains(m.role()) && m.capacity() <= 0) {
                    issues.add(Issue.error("capacidade-invalida", "Máquina '" + m.id() + "': papel '" + m.role()
                            + "' precisa de capacity > 0"));
                }
            }
            for (Tech t : d.techs().values()) {
                t.requires().forEach(x -> ref("tecnologia", t.id(), "pré-requisito", x, d.techs()));
                t.cost().keySet().forEach(x -> ref("tecnologia", t.id(), "material de custo", x, d.materials()));
                t.unlocks().machines().forEach(x -> ref("tecnologia", t.id(), "máquina", x, d.machines()));
                t.unlocks().recipes().forEach(x -> ref("tecnologia", t.id(), "receita", x, d.recipes()));
                positive("tecnologia", t.id(), t.cost());
            }
            for (Goal g : d.goals().values()) {
                if (g.deliver().isEmpty()) {
                    issues.add(Issue.error("meta-vazia", "Meta '" + g.id() + "' não pede nenhum material"));
                }
                g.deliver().keySet().forEach(x -> ref("meta", g.id(), "material", x, d.materials()));
                positive("meta", g.id(), g.deliver());
            }
        }

        void ref(String kind, String owner, String what, String id, Map<String, ?> target) {
            if (id == null || !target.containsKey(id)) {
                issues.add(Issue.error("referencia-inexistente", kind + " '" + owner + "': " + what + " '" + id + "' não existe"));
            }
        }

        void positive(String kind, String owner, Map<String, Integer> qty) {
            qty.forEach((k, v) -> {
                if (v == null || v <= 0) {
                    issues.add(Issue.error("quantidade-invalida", kind + " '" + owner + "': quantidade de '" + k + "' deve ser > 0"));
                }
            });
        }

        // ---------- ciclos ----------

        void checkCycles() {
            Map<String, Integer> state = new HashMap<>(); // 1 = visitando, 2 = concluído
            for (String id : d.techs().keySet()) {
                dfs(id, state, new ArrayDeque<>());
            }
        }

        void dfs(String id, Map<String, Integer> state, Deque<String> path) {
            Integer s = state.get(id);
            if (s != null && s == 2) return;
            if (s != null) {
                List<String> cycle = new ArrayList<>(path);
                cycle = cycle.subList(cycle.indexOf(id), cycle.size());
                issues.add(Issue.error("ciclo", "Pré-requisitos circulares: " + String.join(" → ", cycle) + " → " + id));
                return;
            }
            Tech t = d.techs().get(id);
            if (t == null) return;
            state.put(id, 1);
            path.addLast(id);
            t.requires().forEach(r -> dfs(r, state, path));
            path.removeLast();
            state.put(id, 2);
        }

        // ---------- alcançabilidade ----------

        /** Máquinas iniciais mais as liberadas pelas tecnologias dadas. */
        Set<Machine> machines(Collection<String> techs) {
            Set<Machine> ms = new LinkedHashSet<>();
            d.machines().values().stream().filter(Machine::startUnlocked).forEach(ms::add);
            for (String t : techs) {
                for (String m : d.techs().get(t).unlocks().machines()) ms.add(d.machines().get(m));
            }
            return ms;
        }

        /** Categorias de processo disponíveis com as máquinas iniciais mais as liberadas pelas tecnologias dadas. */
        Set<String> categories(Collection<String> techs) {
            Set<String> cats = new HashSet<>();
            machines(techs).forEach(m -> cats.addAll(m.categories()));
            return cats;
        }

        /**
         * Materiais que podem ser produzidos tendo exatamente essas tecnologias pesquisadas. Uma máquina só
         * conta depois que o custo de construção dela e algum combustível dela são produzíveis (as virtuais não são
         * construídas: contam sempre).
         */
        Set<String> obtainable(Collection<String> techs) {
            return reach(techs).materials();
        }

        /** O que dá para ter com essas tecnologias: materiais produzíveis e se há energia elétrica. */
        record Reach(Set<String> materials, boolean electric) {}

        /**
         * Como {@link #obtainable}, e também se algum gerador pode funcionar (custo e combustível produzíveis).
         * Máquinas que usam energia só contam quando há gerador.
         */
        Reach reach(Collection<String> techs) {
            List<Recipe> recipes = new ArrayList<>();
            for (String t : techs) {
                for (String r : d.techs().get(t).unlocks().recipes()) recipes.add(d.recipes().get(r));
            }
            Set<Machine> waiting = machines(techs);
            Set<String> cats = new HashSet<>();
            Set<String> mats = new HashSet<>();
            boolean electric = false;
            boolean changed = true;
            while (changed) {
                changed = false;
                for (var it = waiting.iterator(); it.hasNext(); ) {
                    Machine m = it.next();
                    boolean fueled = (m.fuel().isEmpty() || m.fuel().keySet().stream().anyMatch(mats::contains))
                            && mats.containsAll(m.coolant().keySet());
                    boolean powered = !m.usesPower() || electric;
                    if (m.virtual() || (mats.containsAll(m.cost().keySet()) && fueled && powered)) {
                        cats.addAll(m.categories());
                        if (m.isGenerator() && m.power() > 0) electric = true;
                        m.waste().forEach((x, product) -> { if (mats.contains(x)) mats.add(product); });
                        it.remove();
                        changed = true;
                    }
                }
                for (Recipe r : recipes) {
                    if (cats.contains(r.category()) && mats.containsAll(r.inputs().keySet())
                            && mats.addAll(r.outputs().keySet())) changed = true;
                }
            }
            return new Reach(mats, electric);
        }

        /** Simula o jogo: pesquisa tudo o que for possível, repetindo até não mudar mais. */
        void checkReachability() {
            Set<String> researched = new LinkedHashSet<>();
            Set<String> mats = obtainable(researched);
            boolean changed = true;
            while (changed) {
                changed = false;
                for (Tech t : d.techs().values()) {
                    if (!researched.contains(t.id()) && researched.containsAll(t.requires())
                            && mats.containsAll(t.cost().keySet())) {
                        researched.add(t.id());
                        changed = true;
                    }
                }
                if (changed) mats = obtainable(researched);
            }
            for (Tech t : d.techs().values()) {
                if (researched.contains(t.id())) continue;
                List<String> why = new ArrayList<>();
                t.requires().stream().filter(r -> !researched.contains(r)).forEach(r -> why.add("requer '" + r + "', que também é inalcançável"));
                for (String m : t.cost().keySet()) if (!mats.contains(m)) why.add("custo usa '" + m + "', que nunca é produzido");
                issues.add(Issue.error("tecnologia-inalcancavel", "Tecnologia '" + t.id() + "' nunca pode ser pesquisada: " + String.join("; ", why)));
            }
            for (Material m : d.materials().values()) {
                if (!mats.contains(m.id())) {
                    issues.add(Issue.error("material-inalcancavel", "Material '" + m.id() + "' nunca pode ser obtido"));
                }
            }
        }

        Set<String> ancestors(String techId) {
            Set<String> seen = new LinkedHashSet<>();
            Deque<String> todo = new ArrayDeque<>(d.techs().get(techId).requires());
            while (!todo.isEmpty()) {
                String t = todo.pop();
                if (seen.add(t)) todo.addAll(d.techs().get(t).requires());
            }
            return seen;
        }

        /**
         * Máquinas que usam energia: com tudo pesquisado precisa haver gerador (erro); e, quando a pesquisa que
         * libera a máquina termina, já deve haver gerador com essa pesquisa e as anteriores (aviso).
         */
        void checkPower() {
            boolean any = d.machines().values().stream().anyMatch(Machine::usesPower);
            if (!any) return;
            if (!reach(d.techs().keySet()).electric()) {
                issues.add(Issue.error("sem-gerador", "Há máquinas que usam energia, mas nenhum gerador pode funcionar"));
                return;
            }
            for (Tech t : d.techs().values()) {
                List<String> powered = t.unlocks().machines().stream()
                        .filter(id -> d.machines().get(id) != null && d.machines().get(id).usesPower()).toList();
                if (powered.isEmpty()) continue;
                Set<String> scope = new HashSet<>(ancestors(t.id()));
                scope.add(t.id());
                if (!reach(scope).electric()) {
                    issues.add(Issue.warning("energia-fora-dos-requisitos", "Tecnologia '" + t.id() + "' libera " + powered
                            + ", que usam energia, mas nenhum gerador funciona só com ela e seus pré-requisitos"));
                }
            }
        }

        /** Quando os pré-requisitos estão prontos, o jogador deve conseguir pagar a pesquisa. */
        void checkCostsWithinPrerequisites() {
            for (Tech t : d.techs().values()) {
                if (t.cost().isEmpty()) continue;
                Set<String> mats = obtainable(ancestors(t.id()));
                List<String> missing = t.cost().keySet().stream().filter(m -> !mats.contains(m)).toList();
                if (!missing.isEmpty()) {
                    issues.add(Issue.warning("custo-fora-dos-requisitos", "Tecnologia '" + t.id() + "': o custo usa " + missing
                            + ", que não é produzível só com seus pré-requisitos. Adicione o pré-requisito que libera esse material."));
                }
            }
        }

        /**
         * Com tudo pesquisado, toda máquina precisa ser pagável (erro). E, quando a pesquisa que a libera
         * termina, o custo já deve ser produzível com essa pesquisa e as anteriores (aviso).
         */
        void checkBuildCosts() {
            Set<String> mats = obtainable(d.techs().keySet());
            Map<String, Set<String>> unlockedBy = new HashMap<>();
            for (Tech t : d.techs().values()) {
                for (String m : t.unlocks().machines()) unlockedBy.computeIfAbsent(m, k -> new LinkedHashSet<>()).add(t.id());
            }
            for (Machine m : d.machines().values()) {
                if (m.virtual() || m.cost().isEmpty()) continue;
                List<String> never = m.cost().keySet().stream().filter(x -> !mats.contains(x)).toList();
                if (!never.isEmpty()) {
                    issues.add(Issue.error("maquina-impagavel", "Máquina '" + m.id() + "' nunca pode ser construída: o custo usa "
                            + never + ", que nunca é produzido"));
                    continue;
                }
                Set<String> techs = unlockedBy.getOrDefault(m.id(), Set.of());
                if (m.startUnlocked() || techs.isEmpty()) {
                    Set<String> start = obtainable(List.of());
                    // disponível desde o início: o custo deve sair só do que se obtém sem pesquisar
                    List<String> missing = m.cost().keySet().stream().filter(x -> !start.contains(x)).toList();
                    if (!missing.isEmpty() && m.startUnlocked()) {
                        issues.add(Issue.warning("custo-de-construcao-fora-dos-requisitos", "Máquina '" + m.id()
                                + "' começa liberada, mas o custo usa " + missing + ", que não é produzível no início"));
                    }
                    continue;
                }
                // basta uma das pesquisas que liberam a máquina permitir pagá-la
                List<String> best = null;
                for (String t : techs) {
                    Set<String> scope = ancestors(t);
                    scope.add(t);
                    Set<String> have = obtainable(scope);
                    List<String> missing = m.cost().keySet().stream().filter(x -> !have.contains(x)).toList();
                    if (best == null || missing.size() < best.size()) best = missing;
                }
                if (!best.isEmpty()) {
                    issues.add(Issue.warning("custo-de-construcao-fora-dos-requisitos", "Máquina '" + m.id() + "': o custo usa " + best
                            + ", que não é produzível quando ela é liberada. Adicione o pré-requisito que libera esse material."));
                }
            }
        }

        void checkRecipesHaveMachines() {
            for (Tech t : d.techs().values()) {
                Set<String> scope = ancestors(t.id());
                scope.add(t.id());
                Set<String> cats = categories(scope);
                for (String r : t.unlocks().recipes()) {
                    String cat = d.recipes().get(r).category();
                    if (!cats.contains(cat)) {
                        issues.add(Issue.warning("receita-sem-maquina-liberada", "Tecnologia '" + t.id() + "' libera a receita '" + r
                                + "', mas nenhuma máquina da categoria '" + cat + "' está liberada até esse ponto"));
                    }
                }
            }
        }

        // ---------- itens sem uso ----------

        void checkUnused() {
            Set<String> consumed = new HashSet<>();
            Set<String> usedResources = new HashSet<>();
            d.recipes().values().forEach(r -> {
                consumed.addAll(r.inputs().keySet());
                if (r.resource() != null) usedResources.add(r.resource());
            });
            d.techs().values().forEach(t -> consumed.addAll(t.cost().keySet()));
            d.goals().values().forEach(g -> consumed.addAll(g.deliver().keySet()));
            d.machines().values().forEach(m -> {
                consumed.addAll(m.fuel().keySet());
                consumed.addAll(m.coolant().keySet());
                consumed.addAll(m.cost().keySet());
            });
            for (Material m : d.materials().values()) {
                if (!m.finalProduct() && !consumed.contains(m.id())) {
                    issues.add(Issue.warning("material-sem-uso", "Material '" + m.id()
                            + "' não é consumido por nenhuma receita, pesquisa, combustível nem construção (se for subproduto, precisa de destino; se for objetivo, marque \"final\": true)"));
                }
            }
            Set<String> unlockedMachines = new HashSet<>();
            Set<String> unlockedRecipes = new HashSet<>();
            d.techs().values().forEach(t -> {
                unlockedMachines.addAll(t.unlocks().machines());
                unlockedRecipes.addAll(t.unlocks().recipes());
            });
            for (Machine m : d.machines().values()) {
                if (!m.startUnlocked() && !unlockedMachines.contains(m.id())) {
                    issues.add(Issue.warning("maquina-nunca-liberada", "Máquina '" + m.id() + "' não é liberada por nenhuma tecnologia"));
                }
            }
            for (Recipe r : d.recipes().values()) {
                if (!unlockedRecipes.contains(r.id())) {
                    issues.add(Issue.warning("receita-nunca-liberada", "Receita '" + r.id() + "' não é liberada por nenhuma tecnologia"));
                }
            }
            for (Resource r : d.resources().values()) {
                if (!usedResources.contains(r.id())) {
                    issues.add(Issue.warning("recurso-sem-extracao", "Recurso '" + r.id() + "' aparece no mapa mas nenhuma receita o extrai"));
                }
            }
        }

        void checkTiers() {
            for (Goal g : d.goals().values()) {
                List<String> above = g.deliver().keySet().stream().filter(m -> d.materials().get(m).tier() > g.tier()).toList();
                if (!above.isEmpty()) {
                    issues.add(Issue.warning("meta-acima-do-tier", "Meta '" + g.id() + "' (tier " + g.tier() + ") pede " + above
                            + ", de tier maior"));
                }
            }
            for (Tech t : d.techs().values()) {
                for (String r : t.requires()) {
                    Tech req = d.techs().get(r);
                    if (req.tier() > t.tier()) {
                        issues.add(Issue.warning("tier-invertido", "Tecnologia '" + t.id() + "' (tier " + t.tier()
                                + ") requer '" + r + "' (tier " + req.tier() + ")"));
                    }
                }
            }
        }
    }
}
