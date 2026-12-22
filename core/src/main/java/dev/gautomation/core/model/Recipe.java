package dev.gautomation.core.model;

import java.util.Map;

/**
 * Uma receita de processo.
 *
 * @param category categoria de processo; qualquer máquina com essa categoria pode executá-la
 * @param time     duração em segundos na velocidade base
 * @param resource nó de recurso sobre o qual a máquina precisa estar (receitas de extração), ou null
 * @param inputs   material → quantidade consumida
 * @param outputs  material → quantidade produzida; saídas além da primeira são subprodutos
 */
public record Recipe(
        String id,
        String name,
        String category,
        double time,
        String resource,
        Map<String, Integer> inputs,
        Map<String, Integer> outputs) {

    public Recipe {
        inputs = Norm.map(inputs);
        outputs = Norm.map(outputs);
        if (time <= 0) time = 1.0;
    }
}
