package dev.gautomation.core.model;

import java.util.List;
import java.util.Map;

/**
 * Um nó da árvore tecnológica.
 *
 * @param category produção, logística, fluidos, química, upgrade ou objetivo (apenas apresentação)
 * @param requires ids das pesquisas pré-requisito
 * @param cost     material → quantidade consumida para pesquisar
 */
public record Tech(
        String id,
        String name,
        int tier,
        String category,
        List<String> requires,
        Map<String, Integer> cost,
        Unlocks unlocks,
        String description) {

    public Tech {
        requires = Norm.list(requires);
        cost = Norm.map(cost);
        if (unlocks == null) unlocks = Unlocks.NONE;
    }
}
