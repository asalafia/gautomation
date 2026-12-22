package dev.gautomation.core.research;

import java.util.List;
import java.util.Map;

/**
 * Progresso da pesquisa, para o save.
 *
 * @param completed pesquisas concluídas; {@link #ALL} sozinho marca "todas" (mundos de antes da pesquisa)
 * @param current   pesquisa em andamento, ou null
 * @param progress  pesquisa → material → quanto já foi entregue (inclui pesquisas pausadas)
 * @param stock     o que está guardado no Núcleo Central
 */
public record ResearchState(List<String> completed, String current, Map<String, Map<String, Integer>> progress,
                            Map<String, Integer> stock) {

    public static final String ALL = "*";

    public ResearchState {
        completed = completed == null ? List.of() : List.copyOf(completed);
        progress = progress == null ? Map.of() : Map.copyOf(progress);
        stock = stock == null ? Map.of() : Map.copyOf(stock);
    }

    public static ResearchState empty() {
        return new ResearchState(null, null, null, null);
    }

    /** Tudo concluído: para mundos salvos antes de a pesquisa existir, que já têm qualquer máquina. */
    public static ResearchState allDone() {
        return new ResearchState(List.of(ALL), null, null, null);
    }
}
