package dev.gautomation.core.model;

import java.util.List;

/** Conteúdo de pack.json: identifica um pacote de dados e de quais outros ele depende. */
public record PackManifest(String id, String name, String version, List<String> dependsOn) {

    public PackManifest {
        dependsOn = Norm.list(dependsOn);
    }
}
