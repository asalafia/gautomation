package dev.gautomation.core.build;

/** Resultado de colocar ou remover: a construção afetada, ou o motivo da recusa. */
public record BuildResult(Building building, Rejection rejection) {

    public static BuildResult ok(Building b) {
        return new BuildResult(b, null);
    }

    public static BuildResult rejected(Rejection r) {
        return new BuildResult(null, r);
    }

    public boolean isOk() {
        return rejection == null;
    }
}
