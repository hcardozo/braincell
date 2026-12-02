package com.braincell.model.score;

/**
 * Dimensions of the BrainCell Score and their initial weights (Plan de Trabajo, Tabla 12).
 */
public enum ScoreDimension {
    ARCHITECTURE("Arquitectura", 30),
    CODE_QUALITY("Calidad del código", 25),
    SECURITY("Seguridad del código", 20),
    DEPENDENCIES("Dependencias", 25);

    private final String label;
    private final int weight;

    ScoreDimension(String label, int weight) {
        this.label = label;
        this.weight = weight;
    }

    public String label() {
        return label;
    }

    public int weight() {
        return weight;
    }
}
