package dev.gautomation.core.factory;

import java.util.List;
import java.util.Map;

/** O que os clientes precisam para desenhar o funcionamento de uma região. */
public record FactoryView(long tick, List<MachineView> machines, List<BeltView> belts, List<StorageView> storages,
                          List<PipeView> pipes) {

    /** @param progress fração do ciclo (0..1) */
    public record MachineView(long id, Status status, double progress, String recipe) {}

    /** @param speed tiles por tick, para o cliente animar entre atualizações */
    public record BeltView(long id, double speed, List<BeltItem> items) {}

    public record StorageView(long id, int total, int capacity) {}

    /**
     * Energia de uma construção e da rede dela.
     *
     * @param machineKw    kW que a máquina pede a toda velocidade, ou que o gerador fornece no máximo
     * @param connected    se algum poste a alcança
     * @param satisfaction fração do pedido que a rede está dando (0..1)
     * @param load         gerador: fração da potência em uso
     * @param capacity     kW de geradores ao alcance da rede agora (com a sobra que chega pela linha de alta tensão)
     * @param demand       kW pedidos pelas máquinas da rede
     * @param supplied     kW fornecidos
     * @param reserve      kW que os acumuladores da rede podem dar agora
     * @param charging     kW líquidos para os acumuladores (negativo = descarregando)
     * @param stored       kJ guardados nos acumuladores da rede
     * @param storage      kJ que cabem nos acumuladores da rede
     * @param flow         acumulador: kW dele (negativo = descarregando)
     * @param limit        kW que os fios da rede levam no máximo (0 = sem limite)
     * @param highVoltage  se é uma linha de alta tensão (torres e subestações)
     * @param linked       rede de postes: se está ligada a uma linha de alta tensão
     * @param transfer     linha: kW que ela leva; rede de postes: kW recebidos da linha (negativo = enviados)
     * @param locals       linha: redes de postes ligadas a ela
     * @param belts        esteiras que a rede pode acelerar
     * @param beltKw       kW que elas estão usando, da sobra dos geradores
     * @param microwave    se é um enlace de micro-ondas; {@code locals} são as linhas ligadas a ele
     * @param wireless     linha: kW recebidos por micro-ondas (negativo = enviados)
     * @param loss         enlace: fração perdida no caminho
     */
    public record PowerInfo(double machineKw, boolean connected, double satisfaction, double load, double capacity,
                            double demand, double supplied, int poles, int consumers, int generators,
                            double reserve, double charging, double stored, double storage, int accumulators,
                            double flow, double limit, boolean highVoltage, boolean linked, double transfer,
                            int locals, int belts, double beltKw, boolean microwave,
                            double wireless, double loss) {}

    /** Tubo ou tanque. @param fill fração ocupada da rede dele (0..1); fluid null se vazia */
    public record PipeView(long id, String fluid, double fill) {}

    /**
     * Detalhes de uma construção, para o painel de inspeção.
     *
     * @param capacity    itens (armazenamento) ou unidades de fluido da rede (tubo, tanque)
     * @param fluid       fluido da rede (tubo, tanque) ou que passa (bomba, válvula)
     * @param amount      fluido na rede
     * @param networkSize peças da rede
     * @param flow        unidades por segundo que passam (bomba, válvula) ou tiles por segundo (esteira)
     * @param fuelTypes   combustíveis que a máquina aceita (vazio se não queima nada)
     * @param fuel        combustível guardado
     * @param fuelSeconds segundos de trabalho que o combustível ainda dá (num gerador, a plena carga)
     * @param power       energia: da máquina (que usa ou gera) e da rede dela; null se não tem nada com energia
     */
    public record Inspect(long id, String machine, String kind, Status status, String recipe, List<String> recipeOptions,
                          Map<String, Integer> inputs, Map<String, Integer> outputs, double progress,
                          double cycleSeconds, List<BeltItem> items, int capacity,
                          String fluid, double amount, int networkSize, double flow,
                          List<String> fuelTypes, Map<String, Integer> fuel, double fuelSeconds, PowerInfo power) {

        public Inspect(long id, String machine, String kind, Status status, String recipe, List<String> recipeOptions,
                       Map<String, Integer> inputs, Map<String, Integer> outputs, double progress,
                       double cycleSeconds, List<BeltItem> items, int capacity,
                       String fluid, double amount, int networkSize, double flow,
                       List<String> fuelTypes, Map<String, Integer> fuel, double fuelSeconds) {
            this(id, machine, kind, status, recipe, recipeOptions, inputs, outputs, progress, cycleSeconds, items,
                    capacity, fluid, amount, networkSize, flow, fuelTypes, fuel, fuelSeconds, null);
        }

        public Inspect(long id, String machine, String kind, Status status, String recipe, List<String> recipeOptions,
                       Map<String, Integer> inputs, Map<String, Integer> outputs, double progress,
                       double cycleSeconds, List<BeltItem> items, int capacity,
                       String fluid, double amount, int networkSize, double flow) {
            this(id, machine, kind, status, recipe, recipeOptions, inputs, outputs, progress, cycleSeconds, items,
                    capacity, fluid, amount, networkSize, flow, List.of(), Map.of(), 0);
        }
    }
}
