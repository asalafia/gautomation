package dev.gautomation.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.file.Path;

/**
 * Configuração do jogo (prefixo {@code gautomation} no application.properties).
 *
 * @param dataDir             diretório com os packs de dados
 * @param docsDir             diretório servido em /docs
 * @param ticksPerSecond      taxa da simulação
 * @param stateEveryTicks     a cada quantos ticks cada cliente recebe o funcionamento da região que vê
 * @param broadcastEveryTicks a cada quantos ticks o estado é enviado aos clientes
 * @param saveEverySeconds    intervalo do salvamento automático (0 desliga)
 * @param keepAutoSaves       quantos snapshots automáticos manter; manuais nunca são apagados
 * @param worldSeed           seed de um mundo novo: número, texto qualquer, ou vazio para sortear
 * @param unlockAll           modo sandbox: toda máquina e receita disponível sem pesquisar, e construir é de
 *                            graça, sem limite de alcance e sem combustível
 * @param fog                 névoa: o mapa só mostra o que algum jogador já explorou
 */
@ConfigurationProperties("gautomation")
public record GameProperties(
        @DefaultValue("data") String dataDir,
        @DefaultValue("docs") String docsDir,
        @DefaultValue("20") int ticksPerSecond,
        @DefaultValue("20") int broadcastEveryTicks,
        @DefaultValue("4") int stateEveryTicks,
        @DefaultValue("30") int saveEverySeconds,
        @DefaultValue("20") int keepAutoSaves,
        @DefaultValue("") String worldSeed,
        @DefaultValue("false") boolean unlockAll,
        @DefaultValue("true") boolean fog) {

    // String em vez de Path: o conversor do Spring trata Path como recurso e rejeita caminhos com ".."
    public Path dataPath() {
        return Path.of(dataDir);
    }

    public Path docsPath() {
        return Path.of(docsDir);
    }

    /** Seed para um mundo novo: o número informado, o hash do texto, ou uma sorteada. */
    public long resolveSeed() {
        String s = worldSeed == null ? "" : worldSeed.strip();
        if (s.isEmpty()) return new java.security.SecureRandom().nextLong();
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            long h = 1125899906842597L;
            for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i);
            return h;
        }
    }
}
