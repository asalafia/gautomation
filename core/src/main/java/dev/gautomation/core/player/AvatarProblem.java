package dev.gautomation.core.player;

/** Por que uma ação do personagem foi recusada. O texto vai para o jogador. */
public enum AvatarProblem {
    NO_AVATAR("Você ainda não tem personagem neste mundo"),
    TOO_FAR("Longe demais: chegue mais perto"),
    FAR_FROM_CORE("Vá até o Núcleo Central"),
    NOTHING_TO_COLLECT("Nada para coletar à mão aqui"),
    BACKPACK_FULL("A mochila está cheia"),
    NOT_IN_BACKPACK("Você não tem isso na mochila"),
    NOT_IN_CORE("O Núcleo não tem isso"),
    NOTHING_TO_TAKE("Essa construção não guarda itens"),
    NOT_FUEL("Essa construção não queima isso"),
    FUEL_FULL("O combustível dessa construção está cheio"),
    CORE_FULL("O Núcleo está cheio desses materiais");

    private final String message;

    AvatarProblem(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
