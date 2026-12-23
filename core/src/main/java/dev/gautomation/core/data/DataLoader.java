package dev.gautomation.core.data;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Goal;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Material;
import dev.gautomation.core.model.PackManifest;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.model.Resource;
import dev.gautomation.core.model.Tech;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Carrega os packs de dados de um diretório. Cada subdiretório com um {@code pack.json} é um pack;
 * os arquivos de dados são opcionais em cada pack:
 * <pre>
 *   materials.json, resources.json, machines.json, recipes.json, tech_tree.json, goals.json
 * </pre>
 * Os packs são carregados em ordem de dependência ({@code dependsOn}). Um id repetido entre packs é erro.
 */
public final class DataLoader {

    public static final String MANIFEST = "pack.json";

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    public GameData loadPacks(Path dataDir) {
        if (!Files.isDirectory(dataDir)) {
            throw new DataLoadException("Diretório de dados não encontrado: " + dataDir.toAbsolutePath());
        }
        Map<String, Path> dirs = new HashMap<>();
        Map<String, PackManifest> manifests = new HashMap<>();
        try (Stream<Path> children = Files.list(dataDir)) {
            for (Path dir : children.filter(p -> Files.isRegularFile(p.resolve(MANIFEST))).toList()) {
                PackManifest m = read(dir.resolve(MANIFEST), new TypeReference<>() {});
                if (m.id() == null || m.id().isBlank()) {
                    throw new DataLoadException(dir.resolve(MANIFEST) + ": campo 'id' obrigatório");
                }
                if (manifests.containsKey(m.id())) {
                    throw new DataLoadException("Pack '" + m.id() + "' definido em " + dirs.get(m.id()) + " e em " + dir);
                }
                manifests.put(m.id(), m);
                dirs.put(m.id(), dir);
            }
        } catch (IOException e) {
            throw new DataLoadException("Erro ao listar " + dataDir, e);
        }
        if (manifests.isEmpty()) {
            throw new DataLoadException("Nenhum pack (subdiretório com " + MANIFEST + ") em " + dataDir.toAbsolutePath());
        }

        List<PackManifest> order = loadOrder(manifests);
        Merger<Material> materials = new Merger<>("material", Material::id);
        Merger<Resource> resources = new Merger<>("recurso", Resource::id);
        Merger<Machine> machines = new Merger<>("máquina", Machine::id);
        Merger<Recipe> recipes = new Merger<>("receita", Recipe::id);
        Merger<Tech> techs = new Merger<>("tecnologia", Tech::id);
        Merger<Goal> goals = new Merger<>("meta", Goal::id);

        for (PackManifest pack : order) {
            Path dir = dirs.get(pack.id());
            materials.addAll(pack.id(), readOptional(dir.resolve("materials.json"), new TypeReference<>() {}));
            resources.addAll(pack.id(), readOptional(dir.resolve("resources.json"), new TypeReference<>() {}));
            machines.addAll(pack.id(), readOptional(dir.resolve("machines.json"), new TypeReference<>() {}));
            recipes.addAll(pack.id(), readOptional(dir.resolve("recipes.json"), new TypeReference<>() {}));
            techs.addAll(pack.id(), readOptional(dir.resolve("tech_tree.json"), new TypeReference<>() {}));
            goals.addAll(pack.id(), readOptional(dir.resolve("goals.json"), new TypeReference<>() {}));
        }
        return new GameData(order, materials.items, resources.items, machines.items, recipes.items, techs.items,
                goals.items);
    }

    /** Ordem topológica por dependsOn; empates resolvidos por id para a carga ser determinística. */
    private static List<PackManifest> loadOrder(Map<String, PackManifest> manifests) {
        List<PackManifest> sorted = new ArrayList<>(manifests.values());
        sorted.sort(Comparator.comparing(PackManifest::id));
        List<PackManifest> order = new ArrayList<>();
        Set<String> done = new HashSet<>();
        Set<String> visiting = new HashSet<>();
        for (PackManifest m : sorted) {
            visit(m, manifests, done, visiting, order);
        }
        return order;
    }

    private static void visit(PackManifest m, Map<String, PackManifest> all, Set<String> done,
                              Set<String> visiting, List<PackManifest> order) {
        if (done.contains(m.id())) return;
        if (!visiting.add(m.id())) {
            throw new DataLoadException("Dependência circular entre packs envolvendo '" + m.id() + "'");
        }
        for (String dep : m.dependsOn()) {
            PackManifest d = all.get(dep);
            if (d == null) {
                throw new DataLoadException("Pack '" + m.id() + "' depende de '" + dep + "', que não foi encontrado");
            }
            visit(d, all, done, visiting, order);
        }
        visiting.remove(m.id());
        done.add(m.id());
        order.add(m);
    }

    private <T> List<T> readOptional(Path file, TypeReference<List<T>> type) {
        if (!Files.isRegularFile(file)) return List.of();
        List<T> list = read(file, type);
        return list == null ? List.of() : list;
    }

    private <T> T read(Path file, TypeReference<T> type) {
        try {
            return mapper.readValue(Files.readString(file), type);
        } catch (IOException | JacksonException e) {
            throw new DataLoadException("Erro ao ler " + file + ": " + e.getMessage(), e);
        }
    }

    private static final class Merger<T> {
        final String label;
        final Function<T, String> id;
        final Map<String, T> items = new LinkedHashMap<>();
        final Map<String, String> origin = new HashMap<>();

        Merger(String label, Function<T, String> id) {
            this.label = label;
            this.id = id;
        }

        void addAll(String pack, List<T> list) {
            for (T item : list) {
                String key = id.apply(item);
                if (key == null || key.isBlank()) {
                    throw new DataLoadException("Pack '" + pack + "': " + label + " sem id");
                }
                String prev = origin.putIfAbsent(key, pack);
                if (prev != null) {
                    throw new DataLoadException("Pack '" + pack + "': " + label + " '" + key
                            + "' já foi definido(a) pelo pack '" + prev + "'");
                }
                items.put(key, item);
            }
        }
    }
}
