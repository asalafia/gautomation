package dev.gautomation.core.model;

import java.util.List;

/** O que uma pesquisa libera. */
public record Unlocks(List<String> machines, List<String> recipes, List<Effect> effects) {

    public static final Unlocks NONE = new Unlocks(null, null, null);

    public Unlocks {
        machines = Norm.list(machines);
        recipes = Norm.list(recipes);
        effects = Norm.list(effects);
    }
}
