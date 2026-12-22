package dev.gautomation.core.world;

/**
 * Uma jazida: um grupo de tiles do mesmo recurso dentro de um chunk.
 *
 * @param x        tile central (coordenada global)
 * @param y        tile central (coordenada global)
 * @param tiles    quantos tiles a jazida ocupa
 * @param richness multiplicador de rendimento da extração; cresce com a distância da área inicial
 */
public record Deposit(String resource, int x, int y, int tiles, double richness) {
}
