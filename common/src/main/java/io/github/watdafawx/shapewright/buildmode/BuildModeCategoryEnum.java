package io.github.watdafawx.shapewright.buildmode;

import org.joml.Vector4f;

public enum BuildModeCategoryEnum {
    BASIC(new Vector4f(0f, .5f, 1f, .8f)),
    DIAGONAL(new Vector4f(0.56f, 0.28f, 0.87f, .8f)),
    CIRCULAR(new Vector4f(0.29f, 0.76f, 0.3f, .8f)),
    ROOF(new Vector4f(0.83f, 0.87f, 0.23f, .8f)),
    SHAPES(new Vector4f(0.95f, 0.55f, 0.15f, .8f)),
    EDIT(new Vector4f(0.15f, 0.75f, 0.75f, .8f));

    public final Vector4f color;

    BuildModeCategoryEnum(Vector4f color) {
        this.color = color;
    }
}
