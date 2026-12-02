package com.braincell.model.quality;

/**
 * BrainCell Score dimension a quality finding counts against (Plan de Trabajo, Tabla 12).
 */
public enum QualityDimension {
    /** Layer respect, circular dependencies and coupling between components. */
    ARCHITECTURE,
    /** Size of classes and methods, cyclomatic complexity, duplicated code and field injection. */
    CODE
}
