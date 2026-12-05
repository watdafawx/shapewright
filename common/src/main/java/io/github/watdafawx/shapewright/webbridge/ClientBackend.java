package io.github.watdafawx.shapewright.webbridge;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The game side of the web bridge: reads the registry, baked models and sprites on the client thread. */
final class ClientBackend implements BridgeServer.Backend {

    static final int HOP_TIMEOUT_SECONDS = 15;

    private final String loader;
    private final String modVersion;

    /** The catalog and the model-manager identity it was built from (changes on every resource reload). */
    private CatalogData catalog;
    private Object catalogGeneration;

    ClientBackend(String loader, String modVersion) {
        this.loader = loader;
        this.modVersion = modVersion;
    }

    // ---- status --------------------------------------------------------------------------------

    @Override
    public String statusJson() {
        int total = 0, modded = 0;
        Map<String, Integer> namespaces = new TreeMap<>();
        for (ResourceLocation key : BuiltInRegistries.BLOCK.keySet()) {
            total++;
            namespaces.merge(key.getNamespace(), 1, Integer::sum);
            if (!key.getNamespace().equals("minecraft")) modded++;
        }
        JsonObject o = new JsonObject();
        o.addProperty("bridge", 1);
        o.addProperty("mod", Constants.MOD_ID);
        o.addProperty("version", modVersion);
        o.addProperty("mc", "1.21.1");
        o.addProperty("loader", loader);
        o.addProperty("blocks", total);
        o.addProperty("modded", modded);
        JsonObject ns = new JsonObject();
        namespaces.forEach(ns::addProperty);
        o.add("namespaces", ns);
        o.addProperty("inWorld", Minecraft.getInstance().level != null);
        return o.toString();
    }

    @Override
    public String token() {
        return ClientConfig.INSTANCE.getWebBridgeToken();
    }

    @Override
    public Collection<String> extraOrigins() {
        return ClientConfig.INSTANCE.getWebBridgeOrigins();
    }

    @Override
    public void log(String message, Throwable error) {
        Constants.LOG.warn("[WebBridge] {}", message, error);
    }

    // ---- blocks + atlas ------------------------------------------------------------------------

    @Override
    public CatalogData.View blocks(boolean all) throws BridgeServer.BridgeException {
        return onClientThread(() -> catalogOnClientThread(Minecraft.getInstance())).view(all);
    }

    /** Runs on the game thread, waiting up to 15 s; 503 when it cannot. */
    static <T> T onClientThread(java.util.function.Supplier<T> task) throws BridgeServer.BridgeException {
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture<T> future = mc.submit(task);
        try {
            return future.get(HOP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);
            throw new BridgeServer.BridgeException(503, "game busy");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BridgeServer.BridgeException(503, "game busy");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BusyException busy) throw new BridgeServer.BridgeException(503, busy.getMessage());
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new RuntimeException(e.getCause());
        }
    }

    private static final class BusyException extends RuntimeException {
        BusyException(String message) {
            super(message, null, false, false);
        }
    }

    private synchronized CatalogData catalogOnClientThread(Minecraft mc) {
        // Loading overlay up means models and sprites are not baked yet (startup or a resource reload)
        if (mc.getOverlay() != null) throw new BusyException("game busy");
        // The missing model is a fresh object after every resource reload
        Object generation = mc.getModelManager().getMissingModel();
        if (catalog == null || catalogGeneration != generation) {
            long t0 = System.nanoTime();
            catalog = readCatalog(mc);
            catalogGeneration = generation;
            Constants.LOG.info("[WebBridge] read {} blocks in {} ms", catalog.blocks().size(), (System.nanoTime() - t0) / 1_000_000);
        }
        return catalog;
    }

    private static final Direction[] FACES = {Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    private static CatalogData readCatalog(Minecraft mc) {
        RandomSource random = RandomSource.create(42);
        List<int[]> tiles = new ArrayList<>();
        Map<ResourceLocation, int[]> spriteInfo = new HashMap<>(); // sprite name -> {tile index, rgb}; tile -1 = unusable
        List<CatalogData.Entry> entries = new ArrayList<>();

        for (Block block : BuiltInRegistries.BLOCK) {
            BlockState state = block.defaultBlockState();
            if (state.isAir()) continue;
            ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
            try {
                entries.add(readBlock(mc, block, key, state, random, tiles, spriteInfo));
            } catch (RuntimeException | LinkageError e) {
                Constants.LOG.debug("[WebBridge] skipped {}: {}", key, e.toString());
            }
        }
        return new CatalogData(entries, tiles);
    }

    private static CatalogData.Entry readBlock(Minecraft mc, Block block, ResourceLocation key, BlockState state, RandomSource random,
                                               List<int[]> tiles, Map<ResourceLocation, int[]> spriteInfo) {
        BakedModel model = mc.getBlockRenderer().getBlockModel(state);

        // Shapes (default state, no level)
        boolean full = false, solid = false;
        try {
            VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            full = Block.isShapeFullBlock(shape) && state.getRenderShape() == RenderShape.MODEL;
            solid = state.getFluidState().isEmpty() && !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
        } catch (RuntimeException ignored) {
            // blocks whose shape needs a real level: leave false
        }
        boolean cube = full && state.canOcclude();

        // Quads per face; unculled quads (null direction) only count for the face they point at
        BakedQuad[] byFace = new BakedQuad[6];
        boolean tint = false;
        List<BakedQuad> unculled = model.getQuads(state, null, random);
        for (BakedQuad q : unculled) tint |= q.isTinted();
        for (Direction d : FACES) {
            List<BakedQuad> quads = model.getQuads(state, d, random);
            for (BakedQuad q : quads) tint |= q.isTinted();
            if (!quads.isEmpty()) byFace[d.ordinal()] = quads.get(0);
        }
        for (BakedQuad q : unculled) {
            int i = q.getDirection().ordinal();
            if (byFace[i] == null) byFace[i] = q;
        }
        TextureAtlasSprite upSprite = sprite(byFace[Direction.UP.ordinal()]);
        TextureAtlasSprite downSprite = sprite(byFace[Direction.DOWN.ordinal()]);
        TextureAtlasSprite sideSprite = null;
        for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            sideSprite = sprite(byFace[d.ordinal()]);
            if (sideSprite != null) break;
        }
        if (upSprite == null && downSprite == null && sideSprite == null) {
            // no face quads at all (plants, custom models): the particle sprite stands in
            TextureAtlasSprite particle = model.getParticleIcon();
            upSprite = downSprite = sideSprite = particle;
        }

        int[] up = tile(upSprite, tiles, spriteInfo);
        int[] side = tile(sideSprite, tiles, spriteInfo);
        int[] down = tile(downSprite, tiles, spriteInfo);
        int rgb = up[0] >= 0 ? up[1] : side[0] >= 0 ? side[1] : down[0] >= 0 ? down[1] : 0x808080;

        Map<String, List<String>> props = new LinkedHashMap<>();
        StringBuilder def = new StringBuilder(key.toString());
        boolean firstProp = true;
        for (Property<?> p : state.getProperties()) {
            props.put(p.getName(), valueNames(p));
            def.append(firstProp ? '[' : ',').append(p.getName()).append('=').append(valueName(state, p));
            firstProp = false;
        }
        if (!firstProp) def.append(']');

        return new CatalogData.Entry(key.toString(), block.getName().getString(), rgb, cube, full, tint, solid,
                block.asItem() == Items.AIR, up[0], side[0], down[0], props, def.toString());
    }

    private static TextureAtlasSprite sprite(BakedQuad quad) {
        return quad == null ? null : quad.getSprite();
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> p) {
        return p.getName(state.getValue(p));
    }

    private static <T extends Comparable<T>> List<String> valueNames(Property<T> p) {
        List<String> out = new ArrayList<>();
        for (T v : p.getPossibleValues()) out.add(p.getName(v));
        return out;
    }

    /** {tile index in {@code tiles} (-1 none), average rgb} for a sprite, reading its pixels once. */
    private static int[] tile(TextureAtlasSprite sprite, List<int[]> tiles, Map<ResourceLocation, int[]> cache) {
        if (sprite == null) return new int[]{-1, 0x808080};
        SpriteContents contents = sprite.contents();
        ResourceLocation name = contents.name();
        int[] known = cache.get(name);
        if (known != null) return known;
        int[] result = new int[]{-1, 0x808080};
        if (!name.equals(MissingTextureAtlasSprite.getLocation())) {
            try {
                NativeImage img = contents.originalImage;
                int w = contents.width(), h = contents.height(); // one frame: animated sprites use frame 0
                if (w > 0 && h > 0 && img.format() == NativeImage.Format.RGBA && w <= img.getWidth() && h <= img.getHeight()) {
                    Pixels.PixelSource at = (x, y) -> {
                        int p = img.getPixelRGBA(x, y); // 0xAABBGGRR
                        return (p & 0xFF00FF00) | ((p & 0xFF) << 16) | ((p >> 16) & 0xFF);
                    };
                    int[] tile = Pixels.nearest(at, w, h, TilePacker.TILE);
                    int grid = Math.min(Math.max(w, h), 32);
                    int rgb = Pixels.averageRgb(Pixels.nearest(at, w, h, grid));
                    tiles.add(tile);
                    result = new int[]{tiles.size() - 1, rgb};
                }
            } catch (RuntimeException e) {
                Constants.LOG.debug("[WebBridge] cannot read sprite {}: {}", name, e.toString());
            }
        }
        cache.put(name, result);
        return result;
    }

    // ---- schematic upload ----------------------------------------------------------------------

    @Override
    public String saveSchematic(String baseName, byte[] body, boolean overwrite) throws BridgeServer.BridgeException {
        // Parse first: only real structure files get written (gzip or raw NBT; stored gzipped like vanilla)
        CompoundTag root = parseNbt(body);
        if (root == null) throw new BridgeServer.BridgeException(400, "body is not a valid NBT file");
        if (!root.contains("size", Tag.TAG_LIST) || !root.contains("blocks", Tag.TAG_LIST))
            throw new BridgeServer.BridgeException(400, "not a structure file (needs size and blocks)");

        Path folder = SchematicLibrary.FOLDERS.get(0);
        Path target = folder.resolve(baseName + ".nbt");
        try {
            Files.createDirectories(folder);
            Path tmp = Files.createTempFile(folder, ".upload-", ".tmp");
            try {
                NbtIo.writeCompressed(root, tmp);
                if (overwrite) Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                else Files.move(tmp, target);
            } catch (FileAlreadyExistsException e) {
                throw new BridgeServer.BridgeException(409, "a schematic named " + baseName + " already exists; add &overwrite=1 to replace it");
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new BridgeServer.BridgeException(500, "could not write file: " + e.getMessage());
        }
        Constants.LOG.info("[WebBridge] saved schematic {}", target);
        SchematicLibrary.refresh();
        return target.toString().replace('\\', '/');
    }

    static CompoundTag parseNbt(byte[] body) {
        try {
            return NbtIo.readCompressed(new ByteArrayInputStream(body), NbtAccounter.create(64L * 1024 * 1024));
        } catch (IOException | RuntimeException ignored) {
            // not gzip; try raw NBT
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(body))) {
            return NbtIo.read(in, NbtAccounter.create(64L * 1024 * 1024));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
