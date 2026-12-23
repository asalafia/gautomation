package dev.gautomation.core.build;

/** Por que um comando de construção foi recusado. O texto vai para o jogador. */
public enum Rejection {
    UNKNOWN_MACHINE("Máquina desconhecida"),
    NOT_BUILDABLE("Essa máquina não é construída no mapa"),
    BAD_ROTATION("Rotação inválida (use 0 a 3)"),
    OUT_OF_BOUNDS("Posição fora dos limites do mundo"),
    OCCUPIED("Já existe uma construção nesse lugar"),
    AVATAR_IN_THE_WAY("Há um personagem nesse lugar"),
    CORE("O Núcleo Central ocupa esse lugar"),
    ROCK("Não dá para construir sobre rocha"),
    NEEDS_DEPOSIT("Essa máquina precisa ficar sobre uma jazida que ela consiga extrair"),
    NOTHING_HERE("Não há construção nesse lugar"),
    NOT_OWNER("Essa construção é de outro jogador, que não deu permissão a você"),
    LOCKED("Essa máquina ainda não foi pesquisada"),
    TOO_EXPENSIVE("Faltam materiais para essa construção"),
    OUT_OF_REACH("Longe demais do seu personagem"),
    NO_AVATAR("Você ainda não tem personagem neste mundo");

    private final String message;

    Rejection(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
