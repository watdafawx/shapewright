package io.github.watdafawx.shapewright.render;

import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.platform.services.IBlockModels;

/** The loader's {@link IBlockModels}. Not in {@link Services}, because a server loads that class. */
public final class BlockModels {

    public static final IBlockModels INSTANCE = Services.load(IBlockModels.class);

    private BlockModels() {}
}
