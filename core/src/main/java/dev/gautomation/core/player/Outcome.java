package dev.gautomation.core.player;

/** Resultado de uma ação do personagem: quantos itens passaram, ou o motivo da recusa. */
public record Outcome(int count, AvatarProblem problem) {

    public static Outcome ok(int count) {
        return new Outcome(count, null);
    }

    public static Outcome fail(AvatarProblem p) {
        return new Outcome(0, p);
    }

    public boolean isOk() {
        return problem == null;
    }
}
