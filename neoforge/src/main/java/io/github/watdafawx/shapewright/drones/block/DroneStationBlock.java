package io.github.watdafawx.shapewright.drones.block;

import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import io.github.watdafawx.shapewright.drones.security.StationAccess;

import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;

/**
 * The Drone Station block. It faces the player who placed it and has an open front, so it has a shape per facing,
 * lets light through and has no occlusion. All the work happens in {@link DroneStationBlockEntity}; the block only
 * handles placement (only real players, who become the owner), removal (hands back what drones were carrying) and
 * ticking its block entity.
 */
public class DroneStationBlock extends Block implements EntityBlock {
	public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

	private static final VoxelShape SHAPE_NORTH = Shapes.or(box(0, 0, 3, 16, 16, 16), box(0, 0, 0, 16, 4, 3), box(0, 14, 0, 16, 16, 3), box(13, 4, 0, 16, 14, 3), box(0, 4, 0, 3, 14, 3));
	private static final VoxelShape SHAPE_EAST = Shapes.or(box(0, 0, 0, 13, 16, 16), box(13, 0, 0, 16, 4, 16), box(13, 14, 0, 16, 16, 16), box(13, 4, 13, 16, 14, 16), box(13, 4, 0, 16, 14, 3));
	private static final VoxelShape SHAPE_WEST = Shapes.or(box(3, 0, 0, 16, 16, 16), box(0, 0, 0, 3, 4, 16), box(0, 14, 0, 3, 16, 16), box(0, 4, 0, 3, 14, 3), box(0, 4, 13, 3, 14, 16));
	private static final VoxelShape SHAPE_SOUTH = Shapes.or(box(0, 0, 0, 16, 16, 13), box(0, 0, 13, 16, 4, 16), box(0, 14, 13, 16, 16, 16), box(0, 4, 13, 3, 14, 16), box(13, 4, 13, 16, 14, 16));

	public DroneStationBlock(BlockBehaviour.Properties properties) {
		super(properties.sound(SoundType.METAL).strength(4f, 6f).requiresCorrectToolForDrops().noOcclusion().isRedstoneConductor((bs, br, bp) -> false));
		this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
	}

	@Override
	public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
		return switch (state.getValue(FACING)) {
			case NORTH -> SHAPE_NORTH;
			case EAST -> SHAPE_EAST;
			case WEST -> SHAPE_WEST;
			default -> SHAPE_SOUTH;
		};
	}

	@Override
	public boolean propagatesSkylightDown(BlockState state, BlockGetter reader, BlockPos pos) {
		return true;
	}

	@Override
	public int getLightBlock(BlockState state, BlockGetter worldIn, BlockPos pos) {
		return 0;
	}

	@Override
	public VoxelShape getVisualShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
		return Shapes.empty();
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(FACING);
	}

	/**
	 * Only a real player can place a station (it belongs to whoever places it). Machines that place blocks
	 * (deployers, placers, formation planes...) do it without a player or as a "fake player", and are refused.
	 */
	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		if (context.getPlayer() == null || context.getPlayer() instanceof net.neoforged.neoforge.common.util.FakePlayer)
			return null;
		BlockState state = super.getStateForPlacement(context);
		if (state == null)
			return null;
		return state.setValue(FACING, context.getHorizontalDirection().getOpposite());
	}

	@Override
	public BlockState rotate(BlockState state, Rotation rot) {
		return state.setValue(FACING, rot.rotate(state.getValue(FACING)));
	}

	@Override
	public BlockState mirror(BlockState state, Mirror mirrorIn) {
		return state.rotate(mirrorIn.getRotation(state.getValue(FACING)));
	}

	/** Whoever places the station owns it (and its AE2 node). A machine never becomes the owner. */
	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.LivingEntity by, net.minecraft.world.item.ItemStack itemStack) {
		super.setPlacedBy(level, pos, state, by, itemStack);
		if (!level.isClientSide() && by instanceof net.minecraft.server.level.ServerPlayer player
				&& !(player instanceof net.neoforged.neoforge.common.util.FakePlayer)
				&& level.getBlockEntity(pos) instanceof DroneStationBlockEntity station) {
			station.claimOwnership(player);
		}
	}

	/** Sneaking with empty hands takes the acceleration cards back out; AE2's cards put themselves in. */
	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!player.isShiftKeyDown() || !(level.getBlockEntity(pos) instanceof DroneStationBlockEntity station)
				|| station.getUpgrades().isEmpty()) return InteractionResult.PASS;
		if (player instanceof ServerPlayer server) {
			if (!StationAccess.canUse(server, station)) {
				server.displayClientMessage(Component.literal("You may not use this Drone Station."), true);
				return InteractionResult.FAIL;
			}
			station.ejectCards(player);
		}
		return InteractionResult.sidedSuccess(level.isClientSide());
	}

	/** The station is being broken (not just changing state): hand back everything its drones were carrying. */
	@Override
	public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
		if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof DroneStationBlockEntity station) {
			station.onStationBroken(pos);
		}
		super.onRemove(state, level, pos, newState, isMoving);
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new DroneStationBlockEntity(pos, state);
	}

	@Override
	public boolean triggerEvent(BlockState state, Level world, BlockPos pos, int eventID, int eventParam) {
		super.triggerEvent(state, world, pos, eventID, eventParam);
		BlockEntity blockEntity = world.getBlockEntity(pos);
		return blockEntity != null && blockEntity.triggerEvent(eventID, eventParam);
	}

	@Override
	public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		return (world, p, bs, blockEntity) -> {
			if (blockEntity instanceof DroneStationBlockEntity station) {
				station.tick();
			}
		};
	}
}
