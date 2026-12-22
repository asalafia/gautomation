package dev.gautomation.core.world;

/** Tipo de terreno de um tile. Por enquanto só visual; todos são construíveis. */
public enum Terrain {
    GRAMA("grama", "Grama", "#2c4127"),
    CAMPO("campo", "Campo", "#45452b"),
    AREIA("areia", "Areia", "#5e5236"),
    ROCHA("rocha", "Rocha", "#393a3f");

    private final String id;
    private final String label;
    private final String color;

    Terrain(String id, String label, String color) {
        this.id = id;
        this.label = label;
        this.color = color;
    }

    public String id() { return id; }
    public String label() { return label; }
    public String color() { return color; }

    private static final Terrain[] VALUES = values();

    public static Terrain of(int ordinal) {
        return VALUES[ordinal];
    }
}
