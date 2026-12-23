package dev.gautomation.core.goal;

import java.util.List;
import java.util.Map;

/**
 * Metas do mundo, para o save.
 *
 * @param completed metas cumpridas
 * @param progress  meta → material → quanto já foi entregue
 */
public record GoalState(List<String> completed, Map<String, Map<String, Integer>> progress) {

    public GoalState {
        completed = completed == null ? List.of() : List.copyOf(completed);
        progress = progress == null ? Map.of() : Map.copyOf(progress);
    }

    public static GoalState empty() {
        return new GoalState(null, null);
    }
}
