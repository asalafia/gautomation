package dev.gautomation.core.research;

import dev.gautomation.core.model.Effect;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Tech;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A pesquisa do mundo, compartilhada por todos os jogadores.
 * <ul>
 *   <li>O Núcleo Central guarda um estoque comum (coleta manual, esteiras e tubos que encostam nele).</li>
 *   <li>A pesquisa atual é paga aos poucos com esse estoque; laboratórios entregam direto nela.</li>
 *   <li>Concluída, libera máquinas e receitas e soma os efeitos. Pesquisas sem custo concluem sozinhas
 *       quando os pré-requisitos estão feitos (a coleta manual, no início).</li>
 *   <li>Máquina ou receita que nenhuma pesquisa libera está sempre disponível.</li>
 *   <li>Construir também é pago com esse estoque ({@link #missing}, {@link #spend}); remover devolve ({@link #refund}).</li>
 * </ul>
 * Só a thread do tick usa esta classe.
 */
public final class Research {

    /** Máximo de cada material no Núcleo. */
    public static final int STOCK_LIMIT = 100_000;

    public enum Problem {
        UNKNOWN("Pesquisa desconhecida"),
        DONE("Essa pesquisa já foi concluída"),
        LOCKED("Faltam pré-requisitos para essa pesquisa");

        private final String message;

        Problem(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    private final GameData data;
    private final Set<String> completed = new LinkedHashSet<>();
    private String current;
    private final Map<String, Map<String, Integer>> progress = new TreeMap<>();
    private final Map<String, Integer> stock = new TreeMap<>();
    private boolean unlockAll;
    private long version;

    /** Máquina/receita → se alguma pesquisa a libera. */
    private final Set<String> gatedMachines = new HashSet<>();
    private final Set<String> gatedRecipes = new HashSet<>();
    private final Set<String> unlockedMachines = new HashSet<>();
    private final Set<String> unlockedRecipes = new HashSet<>();
    private final Map<String, Double> bonuses = new HashMap<>();
    /** Bônus das metas cumpridas, somados aos das pesquisas. */
    private List<Effect> goalEffects = List.of();

    public Research(GameData data, ResearchState state) {
        this.data = data;
        for (Tech t : data.techs().values()) {
            gatedMachines.addAll(t.unlocks().machines());
            gatedRecipes.addAll(t.unlocks().recipes());
        }
        ResearchState s = state == null ? ResearchState.empty() : state;
        if (s.completed().contains(ResearchState.ALL)) completed.addAll(data.techs().keySet());
        for (String id : s.completed()) if (data.techs().containsKey(id)) completed.add(id);
        // um pré-requisito novo nos dados (ex.: Energia a Vapor antes da Usinagem) conta como feito para quem já
        // passou dele: senão o save ficaria com máquinas que dependem de algo que ninguém pode pesquisar
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>(completed);
        while (!todo.isEmpty()) {
            for (String req : data.techs().get(todo.pop()).requires()) {
                if (data.techs().containsKey(req) && completed.add(req)) todo.add(req);
            }
        }
        if (s.current() != null && data.techs().containsKey(s.current()) && !completed.contains(s.current())) {
            current = s.current();
        }
        s.progress().forEach((tech, items) -> {
            if (data.techs().containsKey(tech) && !completed.contains(tech)) progress.put(tech, new TreeMap<>(items));
        });
        s.stock().forEach((k, v) -> { if (v > 0) stock.put(k, Math.min(v, STOCK_LIMIT)); });
        recompute();
    }

    public ResearchState save() {
        Map<String, Map<String, Integer>> p = new TreeMap<>();
        progress.forEach((k, v) -> p.put(k, Map.copyOf(v)));
        return new ResearchState(List.copyOf(completed), current, p, stock);
    }

    // ---------- leitura ----------

    /** Muda a cada alteração que os jogadores veem (estoque, progresso, conclusões). */
    public long version() {
        return version;
    }

    public Set<String> completed() {
        return java.util.Collections.unmodifiableSet(completed);
    }

    public String current() {
        return current;
    }

    public Map<String, Map<String, Integer>> progress() {
        return java.util.Collections.unmodifiableMap(progress);
    }

    public Map<String, Integer> stock() {
        return java.util.Collections.unmodifiableMap(stock);
    }

    public boolean unlockAll() {
        return unlockAll;
    }

    /** Modo sandbox: toda máquina e receita disponível, sem pesquisar. Não vai para o save. */
    public void setUnlockAll(boolean on) {
        if (unlockAll != on) version++;
        unlockAll = on;
    }

    /** Efeitos das metas cumpridas ({@code Goals}); substitui os anteriores. */
    public void setGoalEffects(List<Effect> effects) {
        goalEffects = List.copyOf(effects);
        recompute();
    }

    public boolean isAvailable(Tech t) {
        return !completed.contains(t.id()) && completed.containsAll(t.requires());
    }

    public boolean machineUnlocked(String id) {
        if (unlockAll || !gatedMachines.contains(id) || unlockedMachines.contains(id)) return true;
        Machine m = data.machines().get(id);
        return m != null && m.startUnlocked();
    }

    public boolean recipeUnlocked(String id) {
        return unlockAll || !gatedRecipes.contains(id) || unlockedRecipes.contains(id);
    }

    /** Soma dos efeitos de pesquisas e metas de um tipo (0.25 = +25%). */
    public double bonus(String type) {
        return bonuses.getOrDefault(type, 0.0);
    }

    /** Quanto de {@code item} a pesquisa atual ainda precisa, descontando o que já está no Núcleo. */
    public int needs(String item) {
        if (current == null) return 0;
        Integer cost = data.techs().get(current).cost().get(item);
        if (cost == null) return 0;
        int have = progress.getOrDefault(current, Map.of()).getOrDefault(item, 0);
        return Math.max(0, cost - have - stock.getOrDefault(item, 0));
    }

    /** O que falta no Núcleo para pagar {@code cost} (vazio se dá para pagar). */
    public Map<String, Integer> missing(Map<String, Integer> cost) {
        Map<String, Integer> out = new TreeMap<>();
        cost.forEach((item, qty) -> {
            int lack = qty - stock.getOrDefault(item, 0);
            if (lack > 0) out.put(item, lack);
        });
        return out;
    }

    // ---------- comandos ----------

    /** Tira {@code cost} do Núcleo. Só chame depois de conferir com {@link #missing}. */
    public void spend(Map<String, Integer> cost) {
        if (!missing(cost).isEmpty()) throw new IllegalStateException("estoque insuficiente para " + cost);
        cost.forEach((item, qty) -> {
            int left = stock.get(item) - qty;
            if (left == 0) stock.remove(item);
            else stock.put(item, left);
        });
        if (!cost.isEmpty()) version++;
    }

    /** Devolve {@code cost} ao Núcleo (até o limite de cada material); devolve quanto coube no total. */
    public int refund(Map<String, Integer> cost) {
        int total = 0;
        for (var e : cost.entrySet()) total += store(e.getKey(), e.getValue());
        return total;
    }

    /** Escolhe a pesquisa atual (null pausa). O que já foi entregue a outra fica guardado nela. */
    public Problem start(String techId) {
        if (techId == null) {
            if (current != null) version++;
            current = null;
            return null;
        }
        Tech t = data.techs().get(techId);
        if (t == null) return Problem.UNKNOWN;
        if (completed.contains(techId)) return Problem.DONE;
        if (!isAvailable(t)) return Problem.LOCKED;
        if (!techId.equals(current)) version++;
        current = techId;
        return null;
    }

    /** Guarda no Núcleo; devolve quanto coube. */
    public int store(String item, int qty) {
        int have = stock.getOrDefault(item, 0);
        int put = Math.max(0, Math.min(qty, STOCK_LIMIT - have));
        if (put > 0) {
            stock.put(item, have + put);
            version++;
        }
        return put;
    }

    /** Entrega direto na pesquisa atual (laboratórios); devolve quanto foi aceito. */
    public int deliver(String item, int qty) {
        int put = Math.min(qty, needs(item));
        if (put <= 0) return 0;
        progress.computeIfAbsent(current, k -> new TreeMap<>()).merge(item, put, Integer::sum);
        version++;
        return put;
    }

    /** Paga a pesquisa atual com o estoque e conclui o que puder. Devolve as pesquisas concluídas agora. */
    public List<String> tick() {
        List<String> done = new ArrayList<>();
        boolean again = true;
        while (again) {
            again = false;
            for (Tech t : data.techs().values()) {
                if (t.cost().isEmpty() && isAvailable(t)) {
                    complete(t.id(), done);
                    again = true;
                }
            }
        }
        if (current != null) {
            Tech t = data.techs().get(current);
            Map<String, Integer> p = progress.computeIfAbsent(current, k -> new TreeMap<>());
            boolean finished = true;
            for (var c : t.cost().entrySet()) {
                int have = p.getOrDefault(c.getKey(), 0);
                int missing = c.getValue() - have;
                int take = Math.min(missing, stock.getOrDefault(c.getKey(), 0));
                if (take > 0) {
                    p.put(c.getKey(), have + take);
                    int left = stock.get(c.getKey()) - take;
                    if (left == 0) stock.remove(c.getKey());
                    else stock.put(c.getKey(), left);
                    version++;
                }
                if (have + Math.max(take, 0) < c.getValue()) finished = false;
            }
            if (finished) {
                String id = current;
                current = null;
                complete(id, done);
            }
        }
        return done;
    }

    private void complete(String id, List<String> done) {
        completed.add(id);
        progress.remove(id);
        if (id.equals(current)) current = null;
        recompute();
        version++;
        done.add(id);
    }

    private void recompute() {
        unlockedMachines.clear();
        unlockedRecipes.clear();
        bonuses.clear();
        for (String id : completed) {
            Tech t = data.techs().get(id);
            unlockedMachines.addAll(t.unlocks().machines());
            unlockedRecipes.addAll(t.unlocks().recipes());
            for (Effect e : t.unlocks().effects()) bonuses.merge(e.type(), e.value(), Double::sum);
        }
        for (Effect e : goalEffects) bonuses.merge(e.type(), e.value(), Double::sum);
    }
}
