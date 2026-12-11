package io.github.watdafawx.shapewright.buildmode.buildmodes;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import io.github.watdafawx.shapewright.buildmode.BaseBuildMode;
import io.github.watdafawx.shapewright.utilities.BlockSet;

/**
 * Copy and paste. It places nothing through the build pipeline: its clicks go to
 * {@link io.github.watdafawx.shapewright.clipboard.ClipboardClient}.
 */
public class Copy extends BaseBuildMode {

	@Override
	public boolean onClick(BlockSet blocks, BlockPos clickedPos, Player player) {
		return false;
	}

	@Override
	public void findCoordinates(BlockSet blocks, Player player) {
	}
}
