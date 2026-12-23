package dev.gautomation.core.model;

/**
 * Um tipo de nó de recurso no mapa.
 *
 * @param rarity      peso relativo na escolha das jazidas de um chunk
 * @param minDistance distância mínima, em chunks, da área inicial (0 = garantido perto do Núcleo Central)
 * @param color       cor no mapa (#rrggbb)
 * @param chance      se > 0, a jazida é sorteada à parte, com esta chance por chunk, em vez de concorrer por
 *                    {@code rarity}. É o jeito de acrescentar um recurso sem mudar as jazidas que já existem
 */
public record Resource(
        String id,
        String name,
        String material,
        double rarity,
        int minDistance,
        String color,
        double chance) {

    public Resource {
        if (color == null || color.isBlank()) color = "#999999";
    }

    public Resource(String id, String name, String material, double rarity, int minDistance, String color) {
        this(id, name, material, rarity, minDistance, color, 0);
    }
}
