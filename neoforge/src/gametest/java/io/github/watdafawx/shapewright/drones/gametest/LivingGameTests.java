package io.github.watdafawx.shapewright.drones.gametest;

import appeng.api.config.Actionable;
import appeng.api.ids.AEComponents;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.blockentity.storage.DriveBlockEntity;
import io.github.watdafawx.shapewright.living.Blueprint;
import io.github.watdafawx.shapewright.living.Cost;
import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.net.LivingActionC2S;
import io.github.watdafawx.shapewright.living.server.LivingData;
import io.github.watdafawx.shapewright.living.server.LivingServer;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Living builds, server side: items are conserved through every kind of edit. The oracle is
 * independent of the engine: what the player holds plus what stands in the world must not change.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class LivingGameTests {

    private static final ResourceLocation BRICKS = ResourceLocation.withDefaultNamespace("stone_bricks");
    private static final ResourceLocation PLANKS = ResourceLocation.withDefaultNamespace("oak_planks");

    /** A wall along x, standing on a floor the test lays. */
    private static Spec wall(GameTestHelper helper, int height, ResourceLocation material) {
        return Spec.of(Kind.WALL, List.of(helper.absolutePos(new BlockPos(1, 2, 4)), helper.absolutePos(new BlockPos(6, 2, 4))), material)
                .withHeight(height);
    }

    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) helper.setBlock(new BlockPos(x, 1, z), Blocks.BEDROCK);
    }

    private static ServerPlayer builder(GameTestHelper helper, String name) {
        ServerPlayer p = MeGameTests.player(helper, name);
        p.setGameMode(GameType.SURVIVAL);
        p.getInventory().clearContent();
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        p.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("shapewright", "wright_hammer"))));
        return p;
    }

    private static void act(ServerPlayer p, LivingActionC2S.Action action, UUID id, Spec spec) {
        LivingServer.handle(new LivingActionC2S(action, id, spec == null ? new CompoundTag() : spec.save()), p);
        BuildQueue.finish(p.getUUID());
    }

    /** Enough for any one of the specs, plus a few spare. */
    private static Map<Item, Integer> supplies(Spec... specs) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (Spec spec : specs) {
            Cost.total(Blueprint.of(spec).blocks().values()).forEach((item, n) -> out.merge(item, n + 5, Math::max));
        }
        return out;
    }

    private static void give(ServerPlayer p, Map<Item, Integer> items) {
        items.forEach((item, n) -> {
            for (int left = n; left > 0; left -= 64) p.getInventory().add(new ItemStack(item, Math.min(left, 64)));
        });
    }

    private static int inInventory(ServerPlayer p, Item item) {
        return p.getInventory().countItem(item);
    }

    /** What the blocks above the floor are worth. */
    private static Map<Item, Integer> inWorld(GameTestHelper helper) {
        List<net.minecraft.world.level.block.state.BlockState> states = new ArrayList<>();
        for (int x = -1; x < 9; x++) for (int y = 2; y < 12; y++) for (int z = 2; z < 7; z++) {
            states.add(helper.getLevel().getBlockState(helper.absolutePos(new BlockPos(x, y, z))));
        }
        // The test area is boxed in with barriers
        return Cost.total(states.stream().filter(s -> !s.isAir() && !s.is(Blocks.BARRIER)).toList());
    }

    private static void conserved(GameTestHelper helper, ServerPlayer p, Map<Item, Integer> start, String step) {
        Map<Item, Integer> world = inWorld(helper);
        start.forEach((item, n) -> {
            int held = inInventory(p, item), built = world.getOrDefault(item, 0);
            helper.assertTrue(held + built == n,
                    step + ": " + item + " held " + held + " + built " + built + " != " + n);
        });
    }

    private static void matches(GameTestHelper helper, Spec spec, String step) {
        Blueprint.of(spec).blocks().forEach((pos, state) -> helper.assertTrue(
                helper.getLevel().getBlockState(pos).is(state.getBlock()),
                step + ": expected " + state.getBlock() + " at " + pos + ", found " + helper.getLevel().getBlockState(pos).getBlock()));
    }

    @GameTest(template = "empty8")
    public static void livingEditsConserveItems(GameTestHelper helper) {
        floor(helper);
        ServerPlayer p = builder(helper, "living-conserve");
        Spec low = wall(helper, 3, BRICKS);
        Spec tall = wall(helper, 5, BRICKS);
        Spec wooden = wall(helper, 5, PLANKS).withOpenings(List.of(new Opening(Opening.Type.DOOR, 2.5f)));
        Map<Item, Integer> start = supplies(low, tall, wooden);
        give(p, start);
        UUID id = UUID.randomUUID();

        act(p, LivingActionC2S.Action.CREATE, id, low);
        helper.assertTrue(LivingData.get(helper.getLevel()).get(id) != null, "nothing was built");
        helper.assertTrue(!inWorld(helper).isEmpty(), "no blocks in the world");
        matches(helper, low, "create");
        conserved(helper, p, start, "create");

        act(p, LivingActionC2S.Action.UPDATE, id, tall);
        matches(helper, tall, "taller");
        conserved(helper, p, start, "taller");

        act(p, LivingActionC2S.Action.UPDATE, id, wooden);
        matches(helper, wooden, "restyle");
        conserved(helper, p, start, "restyle");

        act(p, LivingActionC2S.Action.UNDO, id, null);
        matches(helper, tall, "undo");
        conserved(helper, p, start, "undo");

        act(p, LivingActionC2S.Action.REMOVE, id, null);
        helper.assertTrue(inWorld(helper).isEmpty(), "blocks left after removal: " + inWorld(helper));
        conserved(helper, p, start, "remove");

        act(p, LivingActionC2S.Action.UNDO, id, null);
        matches(helper, tall, "undo removal");
        conserved(helper, p, start, "undo removal");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void livingRefusesWhatYouCannotAfford(GameTestHelper helper) {
        floor(helper);
        ServerPlayer p = builder(helper, "living-poor");
        Spec spec = wall(helper, 3, BRICKS);
        UUID id = UUID.randomUUID();
        act(p, LivingActionC2S.Action.CREATE, id, spec);
        helper.assertTrue(inWorld(helper).isEmpty(), "built for free");

        // One item short: nothing may be taken or placed
        Map<Item, Integer> cost = Cost.total(Blueprint.of(spec).blocks().values());
        Item first = cost.keySet().iterator().next();
        Map<Item, Integer> almost = new LinkedHashMap<>(cost);
        almost.merge(first, -1, Integer::sum);
        give(p, almost);
        act(p, LivingActionC2S.Action.CREATE, id, spec);
        helper.assertTrue(inWorld(helper).isEmpty(), "built while one item short");
        conserved(helper, p, almost, "refused");
        helper.assertTrue(LivingData.get(helper.getLevel()).get(id) == null, "refused build was remembered");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void livingNeverRefundsMissingOrFreeBlocks(GameTestHelper helper) {
        floor(helper);
        ServerPlayer p = builder(helper, "living-dupe");
        Spec spec = wall(helper, 3, BRICKS);
        Map<Item, Integer> start = supplies(spec);
        give(p, start);
        UUID id = UUID.randomUUID();
        act(p, LivingActionC2S.Action.CREATE, id, spec);

        // A block vanishes without the player getting anything: it must not be refunded
        BlockPos gone = Blueprint.of(spec).blocks().keySet().iterator().next();
        Item lost = helper.getLevel().getBlockState(gone).getBlock().asItem();
        helper.getLevel().setBlock(gone, Blocks.AIR.defaultBlockState(), 2);
        act(p, LivingActionC2S.Action.REMOVE, id, null);
        helper.assertTrue(inInventory(p, lost) == start.get(lost) - 1,
                "after losing one " + lost + " the player holds " + inInventory(p, lost) + " of " + start.get(lost));

        // Built in creative, removed in survival: nothing comes back
        p.getInventory().clearContent();
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("shapewright", "wright_hammer"))));
        p.setGameMode(GameType.CREATIVE);
        UUID free = UUID.randomUUID();
        act(p, LivingActionC2S.Action.CREATE, free, spec);
        helper.assertTrue(!inWorld(helper).isEmpty(), "creative build failed");
        p.setGameMode(GameType.SURVIVAL);
        act(p, LivingActionC2S.Action.REMOVE, free, null);
        helper.assertTrue(inWorld(helper).isEmpty(), "creative build not removed");
        start.keySet().forEach(item -> helper.assertTrue(inInventory(p, item) == 0,
                "creative blocks were refunded: " + inInventory(p, item) + " " + item));
        helper.succeed();
    }

    /** Nothing in the inventory: the ME network pays, and gets it all back on removal. */
    @GameTest(template = "empty8", timeoutTicks = 600)
    public static void livingPaysFromMeNetwork(GameTestHelper helper) {
        floor(helper);
        BlockPos power = new BlockPos(1, 2, 0), drivePos = new BlockPos(2, 2, 0), wap = new BlockPos(1, 3, 0);
        helper.setBlock(power, MeGameTests.ae2("creative_energy_cell"));
        helper.setBlock(drivePos, MeGameTests.ae2("drive"));
        helper.setBlock(wap, MeGameTests.ae2("wireless_access_point").defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
        ((DriveBlockEntity) helper.getBlockEntity(drivePos)).getInternalInventory()
                .setItemDirect(0, new ItemStack(MeGameTests.ae2Item("item_storage_cell_4k")));

        ServerPlayer p = builder(helper, "living-me");
        ItemStack terminal = new ItemStack(MeGameTests.ae2Item("wireless_terminal"));
        ((appeng.items.tools.powered.WirelessTerminalItem) terminal.getItem()).injectAEPower(terminal, 10000, appeng.api.config.Actionable.MODULATE);
        terminal.set(AEComponents.WIRELESS_LINK_TARGET,
                GlobalPos.of(helper.getLevel().dimension(), helper.absolutePos(wap)));
        p.getInventory().setItem(1, terminal);

        Spec spec = wall(helper, 3, BRICKS);
        Map<Item, Integer> stock = supplies(spec);
        UUID id = UUID.randomUUID();
        helper.runAfterDelay(60, () -> {
            IGrid grid = grid(helper, wap);
            helper.assertTrue(grid != null, "no ME network");
            stock.forEach((item, n) -> grid.getStorageService().getInventory()
                    .insert(AEItemKey.of(item), n, Actionable.MODULATE, IActionSource.empty()));
        });
        helper.runAfterDelay(80, () -> {
            act(p, LivingActionC2S.Action.CREATE, id, spec);
            matches(helper, spec, "from ME");
        });
        helper.runAfterDelay(100, () -> {
            Map<Item, Integer> world = inWorld(helper);
            stock.forEach((item, n) -> {
                long left = stored(grid(helper, wap), item);
                helper.assertTrue(left + world.getOrDefault(item, 0) == n,
                        item + ": ME " + left + " + built " + world.getOrDefault(item, 0) + " != " + n);
            });
            act(p, LivingActionC2S.Action.REMOVE, id, null);
        });
        helper.runAfterDelay(120, () -> {
            stock.forEach((item, n) -> {
                long left = stored(grid(helper, wap), item);
                helper.assertTrue(left == n, item + " not returned to ME: " + left + "/" + n
                        + " (inventory " + inInventory(p, item) + ")");
            });
            helper.succeed();
        });
    }

    private static IGrid grid(GameTestHelper helper, BlockPos wap) {
        return helper.getBlockEntity(wap) instanceof IWirelessAccessPoint point ? point.getGrid() : null;
    }

    private static long stored(IGrid grid, Item item) {
        return grid.getStorageService().getInventory().getAvailableStacks().get(AEItemKey.of(item));
    }
}
