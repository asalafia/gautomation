package dev.gautomation.server.auth;

import org.springframework.http.HttpStatus;

/** Recusa de cadastro ou login, com um código estável para o cliente e uma mensagem para o jogador. */
public class AuthException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public AuthException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
