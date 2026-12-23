package dev.gautomation.core.model;

import java.util.List;
import java.util.Map;

/** Todos os dados do jogo depois de juntar os packs, indexados por id na ordem de carga. */
public record GameData(
        List<PackManifest> packs,
        Map<String, Material> materials,
        Map<String, Resource> resources,
        Map<String, Machine> machines,
        Map<String, Recipe> recipes,
        Map<String, Tech> techs,
        Map<String, Goal> goals) {

    public GameData {
        packs = Norm.list(packs);
        materials = Norm.map(materials);
        resources = Norm.map(resources);
        machines = Norm.map(machines);
        recipes = Norm.map(recipes);
        techs = Norm.map(techs);
        goals = Norm.map(goals);
    }

    /** Dados sem metas. */
    public GameData(List<PackManifest> packs, Map<String, Material> materials, Map<String, Resource> resources,
                    Map<String, Machine> machines, Map<String, Recipe> recipes, Map<String, Tech> techs) {
        this(packs, materials, resources, machines, recipes, techs, null);
    }
}
