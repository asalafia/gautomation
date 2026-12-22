package dev.gautomation.server.auth;

/**
 * Um jogador com login. O administrador pode carregar saves (o que troca o mundo de todos);
 * a primeira conta criada no servidor vira administradora.
 */
public record Player(long id, String name, boolean admin) {
}
