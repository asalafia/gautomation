package dev.gautomation.core.factory;

import java.util.List;
import java.util.Map;

/**
 * Estado de funcionamento de uma construção, para o save e para a inspeção.
 * Campos que não se aplicam ficam vazios.
 *
 * @param recipe   receita escolhida (produtoras)
 * @param inputs   insumos guardados (produtoras) ou conteúdo (armazenamento)
 * @param outputs  produtos esperando para sair (produtoras)
 * @param progress ticks já feitos do ciclo atual
 * @param running  se um ciclo está em andamento (os insumos dele já foram consumidos)
 * @param items    itens em trânsito (esteiras e divisores)
 * @param fluid    fluido guardado (tubos e tanques)
 * @param amount   quanto desse fluido. Objeto e não {@code double}: saves anteriores aos fluidos não têm
 *                 o campo, e o leitor de JSON recusa "ausente" num primitivo; ausente vira 0.
 * @param fuel     combustível guardado, ainda não queimado (máquinas a combustível)
 * @param burn     ticks de trabalho que restam do combustível já queimado (ausente vira 0)
 */
public record BuildingState(long id, String recipe, Map<String, Integer> inputs, Map<String, Integer> outputs,
                            double progress, boolean running, List<BeltItem> items, String fluid, Double amount,
                            Map<String, Integer> fuel, Double burn) {

    public BuildingState(long id, String recipe, Map<String, Integer> inputs, Map<String, Integer> outputs,
                         double progress, boolean running, List<BeltItem> items) {
        this(id, recipe, inputs, outputs, progress, running, items, null, 0.0);
    }

    public BuildingState(long id, String recipe, Map<String, Integer> inputs, Map<String, Integer> outputs,
                         double progress, boolean running, List<BeltItem> items, String fluid, Double amount) {
        this(id, recipe, inputs, outputs, progress, running, items, fluid, amount, null, 0.0);
    }

    public BuildingState {
        if (amount == null) amount = 0.0;
        if (burn == null) burn = 0.0;
        fuel = fuel == null ? Map.of() : Map.copyOf(fuel);
        inputs = inputs == null ? Map.of() : Map.copyOf(inputs);
        outputs = outputs == null ? Map.of() : Map.copyOf(outputs);
        items = items == null ? List.of() : List.copyOf(items);
    }
}
