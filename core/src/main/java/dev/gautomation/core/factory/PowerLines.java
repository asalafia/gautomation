package dev.gautomation.core.factory;

import java.util.List;

/**
 * As linhas de alta tensão e os enlaces de micro-ondas, para os clientes desenharem mesmo quando as pontas estão
 * fora da tela.
 *
 * @param nodes torres, subestações e estações de micro-ondas
 * @param lines ligações: em cada rede, o menor conjunto que liga todos os nós
 */
public record PowerLines(List<Node> nodes, List<Line> lines) {

    public static final PowerLines NONE = new PowerLines(List.of(), List.of());

    /** Centro do nó, em tiles, e o alcance dele. */
    public record Node(double x, double y, double wire, boolean microwave) {}

    public record Line(double x0, double y0, double x1, double y1, boolean microwave) {}
}
