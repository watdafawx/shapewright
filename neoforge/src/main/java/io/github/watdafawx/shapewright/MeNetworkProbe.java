package io.github.watdafawx.shapewright;

import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.IPathingService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The ME network of a room in the gallery: links Extended AE's wireless hubs and connectors as a player does with the
 * setup kit, then says which machines really ended up in the network of the ME controller. Loads AE2 classes: ask for the
 * mod first.
 */
final class MeNetworkProbe {
    private MeNetworkProbe() {}

    private static String id(ServerLevel level, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
    }

    private static List<BlockPos> all(ServerLevel level, Collection<BlockPos> cells, String id) {
        return cells.stream().filter(p -> id(level, p).equals(id)).sorted(Comparator.<BlockPos>comparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX)).toList();
    }

    /** What a connector serves: the first machine beside it, by name. */
    private static String serves(ServerLevel level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            String id = id(level, pos.relative(d));
            if (id.startsWith("neoecoae:") || id.equals("ae2:drive") || id.equals("ae2:controller")) return id;
        }
        return "~";
    }

    static void link(ServerLevel level, Collection<BlockPos> cells) {
        List<BlockPos> hubs = all(level, cells, "extendedae:wireless_hub"), here = new ArrayList<>(), drives = new ArrayList<>(), rest = new ArrayList<>();
        for (BlockPos p : all(level, cells, "extendedae:wireless_connect")) {
            String s = serves(level, p);
            (s.equals("ae2:controller") ? here : s.equals("ae2:drive") ? drives : rest).add(p);
        }
        rest.sort(Comparator.comparing(p -> serves(level, p)));
        // no connectors of their own beside the controller: each wall of drives takes a hub for itself, which carries 32 channels
        int full = here.isEmpty() ? Math.min(hubs.size(), drives.size()) : 0;
        List<BlockPos> walls = List.copyOf(drives.subList(0, full)), own = hubs.subList(0, full);
        drives = drives.subList(full, drives.size());
        hubs = hubs.subList(full, hubs.size());
        int links = 0;
        try {
            for (int i = 0; i < Math.min(here.size(), drives.size()); i++, links++) {
                Object a = level.getBlockEntity(here.get(i)), b = level.getBlockEntity(drives.get(i));
                long f = (long) a.getClass().getMethod("getNewFreq").invoke(a);
                a.getClass().getMethod("setFrequency", long.class).invoke(a, f);
                b.getClass().getMethod("setFrequency", long.class).invoke(b, -f);
            }
            for (int i = 0; i < full; i++, links++) {
                Object hub = level.getBlockEntity(own.get(i)), b = level.getBlockEntity(walls.get(i));
                long f = (long) hub.getClass().getMethod("getNewFreq").invoke(hub);
                hub.getClass().getMethod("setFrequency", long.class, int.class).invoke(hub, f, 0);
                b.getClass().getMethod("setFrequency", long.class).invoke(b, -f);
            }
            for (int i = 0; i < Math.min(hubs.size() * 8, rest.size()); i++, links++) {
                Object hub = level.getBlockEntity(hubs.get(i / 8)), b = level.getBlockEntity(rest.get(i));
                long f = (long) hub.getClass().getMethod("getNewFreq").invoke(hub);
                hub.getClass().getMethod("setFrequency", long.class, int.class).invoke(hub, f, i % 8);
                b.getClass().getMethod("setFrequency", long.class).invoke(b, -f);
            }
        } catch (ReflectiveOperationException | NullPointerException e) {
            SelfTest.log("me-network: linking failed, " + e);
        }
        if (links > 0) SelfTest.log("me-network: " + links + " wireless links, " + (full + hubs.size()) + " hubs; connectors left over "
                + (Math.abs(here.size() - drives.size()) + Math.max(0, rest.size() - hubs.size() * 8)));
    }

    private static IGridNode node(ServerLevel level, BlockPos pos) {
        var host = GridHelper.getNodeHost(level, pos);
        if (host == null) return null;
        for (Direction d : Direction.values()) if (host.getGridNode(d) != null) return host.getGridNode(d);
        return null;
    }

    static void report(ServerLevel level, Collection<BlockPos> cells) {
        List<BlockPos> controllers = all(level, cells, "ae2:controller");
        IGridNode root = controllers.isEmpty() ? null : node(level, controllers.get(0));
        if (controllers.isEmpty()) return;
        if (root == null) {
            SelfTest.fail("me-network", "the controller at " + controllers.get(0).toShortString() + " has no network node");
            return;
        }
        IGrid main = root.getGrid();
        IPathingService paths = main.getPathingService();
        SelfTest.log("me-network: controller " + paths.getControllerState() + ", powered " + main.getEnergyService().isNetworkPowered()
                + ", " + main.size() + " nodes, " + paths.getUsedChannels() + " channels, uses "
                + Math.round(main.getEnergyService().getAvgPowerUsage()) + " AE/t");
        Map<String, int[]> seen = new TreeMap<>();
        Map<String, BlockPos> out = new TreeMap<>();
        for (BlockPos pos : cells) {
            IGridNode node = node(level, pos);
            if (node == null) continue;
            String id = id(level, pos);
            int[] n = seen.computeIfAbsent(id, k -> new int[3]);
            n[0]++;
            if (node.getGrid() == main) n[1]++;
            else out.putIfAbsent(id, pos);
            if (node.isActive()) n[2]++;
        }
        seen.forEach((id, n) -> {
            if (n[1] < n[0] || n[2] < n[0]) SelfTest.log("me-network: " + id + ": " + n[1] + " of " + n[0] + " in the network, " + n[2] + " active"
                    + (out.containsKey(id) ? ", one outside at " + out.get(id).toShortString() : ""));
        });
        SelfTest.log("me-network: " + seen.size() + " kinds of machines with a node");
        for (String kind : List.of("extendedae:wireless_hub", "extendedae:wireless_connect")) {
            StringBuilder s = new StringBuilder();
            for (BlockPos p : all(level, cells, kind)) {
                IGridNode node = node(level, p);
                s.append(' ').append(node == null ? "-" : node.getUsedChannels()).append('/').append(node == null ? "-" : node.getMaxChannels());
            }
            if (!s.isEmpty()) SelfTest.log("me-network: channels of " + kind + ":" + s);
        }
        int cables = 0, on = 0;
        for (IGridNode n : main.getNodes()) if (n.getOwner() instanceof appeng.api.implementations.parts.ICablePart) {
            cables++;
            if (n.isActive()) on++;
        }
        SelfTest.log("me-network: " + cables + " cables in the network, " + on + " active");
    }
}
