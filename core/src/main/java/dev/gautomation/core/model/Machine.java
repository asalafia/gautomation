package dev.gautomation.core.model;

import java.util.List;
import java.util.Map;

/**
 * Uma máquina ou peça de infraestrutura.
 *
 * @param kind          agrupamento para interface: producao, fluidos, quimica, logistica, armazenamento, pesquisa
 * @param categories    categorias de processo que a máquina executa; receitas declaram a categoria, não a máquina
 * @param speed         multiplicador de velocidade (1.0 = base)
 * @param startUnlocked disponível desde o início, sem pesquisa
 * @param virtual       não é construída no mapa (ex.: coleta manual)
 * @param width         largura em tiles quando colocada sem rotação (padrão 1)
 * @param height        altura em tiles quando colocada sem rotação (padrão 1)
 * @param role          papel na simulação: {@code belt}, {@code splitter}, {@code storage}, {@code pipe},
 *                      {@code tank}, {@code pump}, {@code valve}, {@code lab}; vazio = decidido pelas categorias
 *                      (com categorias é produtora; sem, não faz nada)
 * @param capacity      itens que cabem (armazenamento), unidades de fluido (tubo, tanque) ou kJ de energia
 *                      (acumulador)
 * @param cost          material → quantidade paga ao construir (e devolvida ao remover)
 * @param fuel          combustível que a máquina queima para funcionar: material → segundos de trabalho por
 *                      unidade. Vazio = não precisa de combustível. Num gerador ({@code generator}) é o que
 *                      ele queima, sólido ou fluido, e os segundos valem a plena carga
 * @param power         kW: o que a máquina consome da rede elétrica para trabalhar a toda velocidade, ou, num
 *                      gerador, o máximo que ele fornece; num acumulador, o máximo que ele carrega ou
 *                      descarrega. 0 = não usa energia
 * @param wire          poste: até que distância (em tiles, entre centros) ele se liga a outros postes; torres e
 *                      subestações, da mesma forma, só entre si
 * @param supply        poste ou subestação: raio da área que abastece; uma máquina com algum tile dentro fica ligada
 * @param tunnel        esteira ou tubo subterrâneo: quantos tiles pode passar por baixo até a outra ponta.
 *                      0 = peça comum
 * @param limit         poste, torre ou subestação: kW que a rede dela leva no máximo; o excesso não passa. 0 = sem limite
 * @param boost         esteira: velocidade a mais quando recebe {@code power} kW da rede (0.25 = +25%). A energia é
 *                      opcional: sem ela, a esteira anda na velocidade normal
 * @param coolant       gerador: fluido de resfriamento → unidades por segundo a plena carga. Sem ele, o gerador para
 * @param waste         gerador: combustível → material que sobra de cada unidade queimada. Sai pela frente (seta)
 * @param loss          estação de micro-ondas: fração da energia perdida no caminho (0.15 = 15%)
 */
public record Machine(
        String id,
        String name,
        String kind,
        int tier,
        List<String> categories,
        double speed,
        boolean startUnlocked,
        boolean virtual,
        int width,
        int height,
        String role,
        int capacity,
        Map<String, Integer> cost,
        Map<String, Double> fuel,
        double power,
        double wire,
        int supply,
        int tunnel,
        double limit,
        double boost,
        Map<String, Double> coolant,
        Map<String, String> waste,
        double loss) {

    /** Maior lado permitido, em tiles. Uma máquina cobre no máximo 2x2 chunks. */
    public static final int MAX_SIZE = 16;

    public static final java.util.Set<String> ROLES = java.util.Set.of("belt", "splitter", "storage", "pipe", "tank", "pump", "valve", "lab",
            "generator", "pole", "accumulator", "tower", "substation", "microwave");

    public Machine {
        if (role != null && role.isBlank()) role = null;
        categories = Norm.list(categories);
        cost = Norm.map(cost);
        fuel = Norm.map(fuel);
        coolant = Norm.map(coolant);
        waste = Norm.map(waste);
        if (speed <= 0) speed = 1.0;
        if (width == 0) width = 1;
        if (height == 0) height = 1;
        if (power < 0) power = 0;
    }

    public Machine(String id, String name, String kind, int tier, List<String> categories, double speed,
                   boolean startUnlocked, boolean virtual, int width, int height, String role, int capacity,
                   Map<String, Integer> cost, Map<String, Double> fuel) {
        this(id, name, kind, tier, categories, speed, startUnlocked, virtual, width, height, role, capacity, cost, fuel,
                0, 0, 0, 0, 0, 0, null, null, 0);
    }

    public Machine(String id, String name, String kind, int tier, List<String> categories, double speed,
                   boolean startUnlocked, boolean virtual, int width, int height, String role, int capacity,
                   Map<String, Integer> cost, Map<String, Double> fuel, double power, double wire, int supply) {
        this(id, name, kind, tier, categories, speed, startUnlocked, virtual, width, height, role, capacity, cost, fuel,
                power, wire, supply, 0, 0, 0, null, null, 0);
    }

    public boolean isGenerator() {
        return "generator".equals(role);
    }

    public boolean isPole() {
        return "pole".equals(role);
    }

    /** Nó de linha de alta tensão: torre ou subestação. */
    public boolean isHighVoltage() {
        return "tower".equals(role) || "substation".equals(role);
    }

    /** Estação de micro-ondas: liga linhas de alta tensão distantes, sem fio. */
    public boolean isMicrowave() {
        return "microwave".equals(role);
    }

    public boolean isAccumulator() {
        return "accumulator".equals(role);
    }

    /** Esteira que anda mais rápido com energia. */
    public boolean isBoostable() {
        return "belt".equals(role) && power > 0 && boost > 0;
    }

    /** Consome energia da rede: uma produtora (sem papel) com {@code power}. */
    public boolean usesPower() {
        return power > 0 && role == null;
    }
}
