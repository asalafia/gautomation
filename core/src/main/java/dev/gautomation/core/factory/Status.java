package dev.gautomation.core.factory;

/** Situação de uma máquina produtora, mostrada ao jogador. */
public enum Status {
    WORKING("Trabalhando"),
    NO_RECIPE("Sem receita"),
    NO_INPUT("Esperando insumos"),
    OUTPUT_FULL("Saída cheia"),
    NO_FUEL("Sem combustível"),
    NO_POWER("Sem energia"),
    IDLE("Sem consumo"),
    CHARGING("Carregando"),
    DISCHARGING("Descarregando"),
    NO_COOLANT("Sem resfriamento");

    private final String label;

    Status(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
