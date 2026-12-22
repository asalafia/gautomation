package dev.gautomation.core.data;

/** Falha ao ler os packs: JSON inválido, id duplicado, dependência ausente ou circular. */
public class DataLoadException extends RuntimeException {

    public DataLoadException(String message) {
        super(message);
    }

    public DataLoadException(String message, Throwable cause) {
        super(message, cause);
    }
}
