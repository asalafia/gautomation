package dev.gautomation.core.factory;

import java.util.List;

/**
 * As linhas de alta tensão, para os clientes desenharem mesmo quando as torres estão fora da tela.
 *
 * @param nodes torres e subestações
 * @param lines cabos: em cada linha, o menor conjunto que liga todos os nós
 */
public record PowerLines(List<Node> nodes, List<Line> lines) {

    public static final PowerLines NONE = new PowerLines(List.of(), List.of());

    /** Centro do nó, em tiles, e o alcance dele. */
    public record Node(double x, double y, double wire) {}

    public record Line(double x0, double y0, double x1, double y1) {}
}
