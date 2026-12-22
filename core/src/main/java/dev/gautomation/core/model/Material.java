package dev.gautomation.core.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Um material do jogo (sólido, líquido ou gás).
 *
 * @param finalProduct marca itens que são objetivo e não precisam ser consumidos por nenhuma receita
 * @param color        cor para desenhar (#rrggbb), opcional
 */
public record Material(
        String id,
        String name,
        int tier,
        MatterState state,
        @JsonProperty("final") boolean finalProduct,
        String color) {

    public Material(String id, String name, int tier, MatterState state, boolean finalProduct) {
        this(id, name, tier, state, finalProduct, null);
    }
}
