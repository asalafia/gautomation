package dev.gautomation.core.model;

/**
 * Efeito numérico de uma pesquisa, ex.: {"type": "extraction_speed", "value": 0.25} = +25%.
 * Tipos conhecidos: extraction_speed, belt_speed, fuel_efficiency, processing_speed, pipe_throughput.
 */
public record Effect(String type, double value) {
}
