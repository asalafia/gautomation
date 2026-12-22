package dev.gautomation.core.factory;

/** Um item numa esteira. {@code pos} vai de 0 (entrada) a 1 (saída) ao longo do tile. */
public record BeltItem(String item, double pos) {}
