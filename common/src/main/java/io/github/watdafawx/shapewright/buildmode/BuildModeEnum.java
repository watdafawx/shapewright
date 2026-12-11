package io.github.watdafawx.shapewright.buildmode;

import io.github.watdafawx.shapewright.AllIcons;
import io.github.watdafawx.shapewright.buildmode.buildmodes.*;

public enum BuildModeEnum {
    DISABLED("normal", new Disabled(), BuildModeCategoryEnum.BASIC, AllIcons.I_DISABLE),
    SINGLE("normal_plus", new Single(), BuildModeCategoryEnum.BASIC, AllIcons.I_SINGLE/*, ModeOptions.OptionEnum.BUILD_SPEED*/),
    LINE("line", new Line(), BuildModeCategoryEnum.BASIC, AllIcons.I_LINE /*, OptionEnum.THICKNESS*/),
    WALL("wall", new Wall(), BuildModeCategoryEnum.BASIC, AllIcons.I_WALL, ModeOptions.OptionEnum.FILL),
    FLOOR("floor", new Floor(), BuildModeCategoryEnum.BASIC, AllIcons.I_FLOOR, ModeOptions.OptionEnum.FILL),
    CUBE("cube", new Cube(), BuildModeCategoryEnum.BASIC, AllIcons.I_CUBE, ModeOptions.OptionEnum.CUBE_FILL),
    DIAGONAL_LINE("diagonal_line", new DiagonalLine(), BuildModeCategoryEnum.DIAGONAL, AllIcons.I_DIAGONAL_LINE /*, OptionEnum.THICKNESS*/),
    DIAGONAL_WALL("diagonal_wall", new DiagonalWall(), BuildModeCategoryEnum.DIAGONAL, AllIcons.I_DIAGONAL_WALL /*, OptionEnum.FILL*/),
    SLOPE_FLOOR("slope_floor", new SlopeFloor(), BuildModeCategoryEnum.DIAGONAL, AllIcons.I_SLOPED_FLOOR, ModeOptions.OptionEnum.RAISED_EDGE),
    CIRCLE("circle", new Circle(), BuildModeCategoryEnum.CIRCULAR, AllIcons.I_CIRCLE, ModeOptions.OptionEnum.CIRCLE_START, ModeOptions.OptionEnum.FILL),
    CYLINDER("cylinder", new Cylinder(), BuildModeCategoryEnum.CIRCULAR, AllIcons.I_CYLINDER, ModeOptions.OptionEnum.CIRCLE_START, ModeOptions.OptionEnum.FILL),
    SPHERE("sphere", new Sphere(), BuildModeCategoryEnum.CIRCULAR, AllIcons.I_SPHERE, ModeOptions.OptionEnum.CIRCLE_START, ModeOptions.OptionEnum.FILL),
//		PYRAMID("pyramid", new Pyramid(), BuildModeCategoryEnum.ROOF),
//		CONE("cone", new Cone(), BuildModeCategoryEnum.ROOF),
    DOME("dome", new Dome(), BuildModeCategoryEnum.ROOF, AllIcons.I_DOME, ModeOptions.OptionEnum.CIRCLE_START, ModeOptions.OptionEnum.FILL),
    SHAPE("shape", new ShapeMode(), BuildModeCategoryEnum.SHAPES, AllIcons.I_SHAPE, ModeOptions.OptionEnum.SHAPE_TEMPLATE, ModeOptions.OptionEnum.SHAPE_SIZING),
    // New modes go at the end: packets send the ordinal
    COPY("copy", new Copy(), BuildModeCategoryEnum.EDIT, AllIcons.I_COPY);

    private final String name;
    public final IBuildMode instance;
    public final BuildModeCategoryEnum category;
    public final AllIcons icon;
    public final ModeOptions.OptionEnum[] options;

    BuildModeEnum(String name, IBuildMode instance, BuildModeCategoryEnum category, AllIcons icon, ModeOptions.OptionEnum... options) {
        this.name = name;
        this.instance = instance;
        this.category = category;
        this.icon = icon;
        this.options = options;
    }

    public String getNameKey() {
        return "shapewright.mode." + name;
    }

    public String getDescriptionKey() {
        return "shapewright.modedescription." + name;
    }

}
