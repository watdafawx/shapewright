package io.github.watdafawx.shapewright;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finishes a Draconic Evolution energy core the way a player does: the four stabilizers by hand, "Assemble Core", then
 * activation. After that every pylon spot of the room has to reach it. Draconic Evolution is not on the class path here,
 * so its methods are called by name. Everything is put back afterwards, for the undo check.
 */
final class EnergyCoreTest {
    private static final int TIER = 8, STABILIZERS = 13, WIDEST = 7, PUSH = 1_000_000;
    private static final int[][] PYLONS = {{22, 11}, {18, 18}, {11, 22}};

    private static BlockPos core;
    /** The mega base holds the room a quarter turn round: its stabilizers and its two power sides lie north and south. */
    private static boolean turned;
    private static final Map<BlockPos, BlockState> before = new LinkedHashMap<>();

    private EnergyCoreTest() {}

    /** Adds the steps; they do nothing in a room without an energy core. */
    static void finish(SelfTest.Seq seq, String name, java.util.function.Supplier<Map<BlockPos, BlockState>> room) {
        seq.then(() -> {
            SelfTest.Seq steps = new SelfTest.Seq(name + "-core");
            core = room.get().entrySet().stream().filter(e -> e.getValue().is(block("energy_core"))).map(Map.Entry::getKey).findFirst().orElse(null);
            if (!BuiltInRegistries.BLOCK.containsKey(id("energy_core"))) core = null;
            if (core == null) return steps;
            turned = !room.get().containsKey(core.offset(PYLONS[1][0] + 1, -2, PYLONS[1][1])); // the foot behind a corner pylon
            return steps.onServerRun(p -> p.teleportTo(p.serverLevel(), core.getX(), core.getY() + 30, core.getZ(), 0, 90)).waitTicks(60) // far away nothing ticks
                    .onServerRun(EnergyCoreTest::assemble)
                    .waitUntil(() -> SelfTest.onServer(p -> (boolean) call(tile(p, core), "validateStructure")), 3000, "the core was never complete")
                    .onServerRun(p -> call(tile(p, core), "toggleActivation"))
                    .waitTicks(40)
                    .onServerRun(EnergyCoreTest::placePylons)
                    .waitTicks(40)
                    .check(name + "-core", () -> SelfTest.onServer(EnergyCoreTest::problems));
        });
    }

    static void takeApart(SelfTest.Seq seq) {
        seq.onServerRun(p -> {
            if (core == null) return;
            if ((boolean) value(tile(p, core), "active")) call(tile(p, core), "toggleActivation");
            // Twice: a multiblock that loses a part puts its other parts back first
            for (int i = 0; i < 2; i++)
                before.forEach((pos, state) -> p.serverLevel().setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS));
            before.clear();
            core = null;
        }).waitTicks(20);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("draconicevolution", path);
    }

    private static Block block(String path) {
        return BuiltInRegistries.BLOCK.get(id(path));
    }

    private static BlockEntity tile(ServerPlayer p, BlockPos pos) {
        return p.serverLevel().getBlockEntity(pos);
    }

    private static Object call(Object on, String method) {
        try {
            return on.getClass().getMethod(method).invoke(on);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(method, e);
        }
    }

    /** A synced field of a Draconic Evolution block. */
    private static Object value(Object on, String field) {
        try {
            return call(on.getClass().getField(field).get(on), "get");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(field, e);
        }
    }

    private static List<BlockPos> stabilizers() {
        return List.of(core.relative(turned ? Direction.SOUTH : Direction.EAST, STABILIZERS), core.relative(turned ? Direction.NORTH : Direction.WEST, STABILIZERS),
                core.above(STABILIZERS), core.below(STABILIZERS));
    }

    /** The three by three of one stabilizer, flat side to the core. */
    private static Iterable<BlockPos> plate(BlockPos middle) {
        boolean upright = middle.getY() == core.getY();
        int x = upright && !turned ? 0 : 1, y = upright ? 1 : 0, z = upright && turned ? 0 : 1;
        return BlockPos.betweenClosed(middle.offset(-x, -y, -z), middle.offset(x, y, z));
    }

    private static void assemble(ServerPlayer p) {
        var level = p.serverLevel();
        before.clear();
        for (BlockPos pos : BlockPos.betweenClosed(core.offset(-WIDEST, -WIDEST, -WIDEST), core.offset(WIDEST, WIDEST, WIDEST)))
            before.put(pos.immutable(), level.getBlockState(pos));
        for (BlockPos middle : stabilizers()) {
            for (BlockPos pos : plate(middle)) {
                before.put(pos.immutable(), level.getBlockState(pos));
                level.setBlockAndUpdate(pos, block("energy_core_stabilizer").defaultBlockState());
            }
            call(tile(p, middle), "onPlaced");
        }
        BlockEntity tile = tile(p, core);
        try {
            Object tier = tile.getClass().getField("tier").get(tile);
            tier.getClass().getMethod("set", int.class).invoke(tier, TIER);
            var build = tile.getClass().getDeclaredMethod("attemptAutoBuild", ServerPlayer.class);
            build.setAccessible(true);
            build.invoke(tile, p);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<BlockPos> pylons() {
        List<BlockPos> all = new ArrayList<>();
        for (int[] at : PYLONS) for (int x : new int[]{-1, 1}) for (int z : new int[]{-1, 1}) all.add(core.offset(x * at[0], -1, z * at[1]));
        return all;
    }

    /** The side of a pylon that looks away from the core: where a power connector goes. */
    private static Direction back(BlockPos pylon) {
        int x = pylon.getX() - core.getX(), z = pylon.getZ() - core.getZ();
        return (turned ? Math.abs(x) > Math.abs(z) : Math.abs(x) >= Math.abs(z)) ? (x < 0 ? Direction.WEST : Direction.EAST) : z < 0 ? Direction.NORTH : Direction.SOUTH;
    }

    private static boolean takesIn(BlockPos pylon) {
        return turned ? pylon.getZ() < core.getZ() : pylon.getX() < core.getX();
    }

    private static void placePylons(ServerPlayer p) {
        var level = p.serverLevel();
        for (BlockPos pos : pylons()) {
            BlockPos glass = pos.relative(back(pos).getOpposite());
            before.put(pos, level.getBlockState(pos));
            before.put(glass, level.getBlockState(glass));
            level.setBlockAndUpdate(pos, block("energy_pylon").defaultBlockState());
            BlockEntity pylon = tile(p, pos);
            call(pylon, "validateStructure");
            if (!takesIn(pos)) continue;
            try { // a new pylon gives power; a click on its sphere turns it round
                pylon.getClass().getMethod("handleRemoteClick", Player.class, BlockHitResult.class)
                        .invoke(pylon, p, new BlockHitResult(Vec3.atCenterOf(glass), Direction.UP, glass, false));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static List<String> problems(ServerPlayer p) {
        var level = p.serverLevel();
        List<String> f = new ArrayList<>();
        BlockEntity tile = tile(p, core);
        if (!(boolean) value(tile, "active")) f.add("the core is not active");
        for (BlockPos middle : stabilizers())
            if (!(tile(p, middle) instanceof BlockEntity s) || !(boolean) value(s, "isValidMultiBlock")) f.add("no large stabilizer at " + middle.subtract(core).toShortString());
        long in = 0, out = 0;
        for (boolean first : new boolean[]{true, false}) for (BlockPos pos : pylons()) {
            if (takesIn(pos) != first) continue; // fill it before anything is taken out
            String at = " at " + pos.subtract(core).toShortString();
            Direction back = back(pos);
            if (!level.getBlockState(pos.relative(back)).isAir()) f.add("no room for a connector behind the pylon" + at);
            if (level.getBlockState(pos.relative(back).below()).isAir()) f.add("no foot behind the pylon" + at);
            var power = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, back);
            if (power == null) {
                f.add("no power connection" + at);
                continue;
            }
            int moved = first ? power.receiveEnergy(PUSH, false) : power.extractEnergy(PUSH / 2, false);
            if (moved != (first ? PUSH : PUSH / 2)) f.add((first ? "took in " : "gave ") + moved + at);
            if (first) in += moved;
            else out += moved;
        }
        SelfTest.log("energy core: tier " + value(tile, "tier") + ", active " + value(tile, "active") + ", " + in + " FE in, " + out + " FE out through " + pylons().size() + " pylons");
        return f;
    }
}
