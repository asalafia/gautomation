package dev.gautomation.core.validation;

/**
 * Um problema encontrado nos dados.
 *
 * @param code identificador estável do tipo de problema, útil para filtrar
 */
public record Issue(Severity severity, String code, String message) {

    static Issue error(String code, String message) {
        return new Issue(Severity.ERROR, code, message);
    }

    static Issue warning(String code, String message) {
        return new Issue(Severity.WARNING, code, message);
    }

    @Override
    public String toString() {
        return severity + " [" + code + "] " + message;
    }
}
