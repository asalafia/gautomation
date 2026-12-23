package dev.gautomation.core.goal;

import dev.gautomation.core.model.Effect;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Goal;
import dev.gautomation.core.research.Research;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Metas de entrega do mundo, uma por vez, em ordem de tier. O nível do mundo é 1 + metas cumpridas.
 * <p>
 * A entrega é um comando dos jogadores e consome o estoque do Núcleo, que também paga as pesquisas: por isso
 * não é automática. Pode ser feita aos poucos. As metas não bloqueiam pesquisas; cumprir dá bônus permanentes.
 * Só a thread do tick usa esta classe.
 */
public final class Goals {

    public enum Problem {
        ALL_DONE("Todas as metas já foram cumpridas"),
        NOTHING_TO_DELIVER("O Núcleo não tem nada do que a meta ainda pede");

        private final String message;

        Problem(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    /** Resultado de uma entrega: a recusa, ou quanto foi entregue e a meta cumprida com isso (ou null). */
    public record Delivery(Problem problem, int count, String completed) {
        public boolean isOk() {
            return problem == null;
        }
    }

    private final List<Goal> order;
    private final Research research;
    private final Set<String> completed = new LinkedHashSet<>();
    private final Map<String, Map<String, Integer>> progress = new TreeMap<>();
    private long version;

    public Goals(GameData data, GoalState state, Research research) {
        this.research = research;
        order = new ArrayList<>(data.goals().values());
        order.sort(Comparator.comparingInt(Goal::tier));
        GoalState s = state == null ? GoalState.empty() : state;
        for (String id : s.completed()) if (data.goals().containsKey(id)) completed.add(id);
        s.progress().forEach((id, items) -> {
            if (data.goals().containsKey(id) && !completed.contains(id)) progress.put(id, new TreeMap<>(items));
        });
        applyEffects();
    }

    public GoalState save() {
        Map<String, Map<String, Integer>> p = new TreeMap<>();
        progress.forEach((k, v) -> p.put(k, Map.copyOf(v)));
        return new GoalState(List.copyOf(completed), p);
    }

    /** Muda a cada entrega. */
    public long version() {
        return version;
    }

    public int level() {
        return completed.size() + 1;
    }

    public Set<String> completed() {
        return Collections.unmodifiableSet(completed);
    }

    /** A meta em andamento, ou null se todas foram cumpridas. */
    public Goal current() {
        for (Goal g : order) if (!completed.contains(g.id())) return g;
        return null;
    }

    /** O que já foi entregue à meta em andamento. */
    public Map<String, Integer> delivered() {
        Goal g = current();
        return g == null ? Map.of() : Collections.unmodifiableMap(progress.getOrDefault(g.id(), Map.of()));
    }

    /** Passa do estoque do Núcleo para a meta em andamento tudo o que ela ainda pede. */
    public Delivery deliver() {
        Goal g = current();
        if (g == null) return new Delivery(Problem.ALL_DONE, 0, null);
        Map<String, Integer> have = progress.getOrDefault(g.id(), Map.of());
        Map<String, Integer> take = new TreeMap<>();
        boolean finished = true;
        for (var e : g.deliver().entrySet()) {
            int missing = Math.max(0, e.getValue() - have.getOrDefault(e.getKey(), 0));
            int qty = Math.min(missing, research.stock().getOrDefault(e.getKey(), 0));
            if (qty > 0) take.put(e.getKey(), qty);
            if (qty < missing) finished = false;
        }
        // "finished" sem nada a entregar: os dados mudaram e a meta passou a pedir menos do que já foi entregue
        if (take.isEmpty() && !finished) return new Delivery(Problem.NOTHING_TO_DELIVER, 0, null);
        research.spend(take);
        version++;
        int count = take.values().stream().mapToInt(Integer::intValue).sum();
        if (!finished) {
            Map<String, Integer> p = progress.computeIfAbsent(g.id(), k -> new TreeMap<>());
            take.forEach((k, v) -> p.merge(k, v, Integer::sum));
            return new Delivery(null, count, null);
        }
        completed.add(g.id());
        progress.remove(g.id());
        applyEffects();
        return new Delivery(null, count, g.id());
    }

    private void applyEffects() {
        List<Effect> effects = new ArrayList<>();
        for (Goal g : order) if (completed.contains(g.id())) effects.addAll(g.effects());
        research.setGoalEffects(effects);
    }
}
