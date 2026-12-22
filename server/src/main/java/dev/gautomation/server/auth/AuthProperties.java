package dev.gautomation.server.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Login (prefixo {@code gautomation.auth}).
 *
 * @param allowRegistration se qualquer um pode criar conta pela tela de login
 * @param sessionDays       quantos dias um login dura sem precisar entrar de novo
 */
@ConfigurationProperties("gautomation.auth")
public record AuthProperties(
        @DefaultValue("true") boolean allowRegistration,
        @DefaultValue("30") int sessionDays) {
}
