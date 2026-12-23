package dev.gautomation.core.model;

import java.util.List;
import java.util.Map;

/**
 * Meta de entrega no Núcleo Central. Cumprir uma meta sobe o nível do mundo.
 *
 * @param tier    ordem das metas (empates: ordem de carga) e o maior tier de material que ela deve pedir
 * @param deliver material → quantidade a entregar
 * @param effects bônus permanentes ao cumprir, iguais aos das pesquisas
 */
public record Goal(String id, String name, int tier, Map<String, Integer> deliver, List<Effect> effects,
                   String description) {

    public Goal {
        deliver = Norm.map(deliver);
        effects = Norm.list(effects);
    }
}
