package dev.gautomation.core.model;

/**
 * Um tipo de nó de recurso no mapa.
 *
 * @param rarity      peso relativo na escolha das jazidas de um chunk
 * @param minDistance distância mínima, em chunks, da área inicial (0 = garantido perto do Núcleo Central)
 * @param color       cor no mapa (#rrggbb)
 */
public record Resource(
        String id,
        String name,
        String material,
        double rarity,
        int minDistance,
        String color) {

    public Resource {
        if (color == null || color.isBlank()) color = "#999999";
    }
}
