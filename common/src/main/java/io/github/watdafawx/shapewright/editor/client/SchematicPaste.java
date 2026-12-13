package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicTransfer;
import io.github.watdafawx.shapewright.shape.SchematicUploader;
import io.github.watdafawx.shapewright.shape.SchematicUploads;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A schematic of the library taken up to be pasted: the copy to show, and its blocks packed to send. The
 * server need not have the file.
 */
record SchematicPaste(String name, EditorClip clip, byte[] data) {

    /** Reads it from the library, or says why it cannot be pasted and returns null. */
    static @Nullable SchematicPaste read(String name) {
        int most = Math.min(ServerConfig.INSTANCE.editorMaxBlocks, SchematicTransfer.MAX_BLOCKS);
        Map<Cell, String> written = SchematicLibrary.blocks(name);
        if (written == null) {
            // Too many to read block by block, or not a schematic at all
            if (SchematicLibrary.oversize(name) != null) return refuse("too_big", most);
            return refuse("schematic.unreadable");
        }
        if (written.size() > most) return refuse("too_big", most);
        var features = Minecraft.getInstance().level.enabledFeatures();
        Map<Cell, BlockState> states = new HashMap<>(SchematicLibrary.states(name));
        states.values().removeIf(state -> !state.getBlock().isEnabled(features));
        if (states.isEmpty()) return refuse("schematic.empty");
        EditorClip clip = EditorClip.of(states, Block::getId);
        if (clip == null) return refuse("schematic.too_wide", EditorClip.MOST_SIDE);
        Map<Cell, String> known = new LinkedHashMap<>(written);
        known.keySet().retainAll(states.keySet());
        byte[] data = SchematicTransfer.encode(known);
        if (data.length > SchematicTransfer.MAX_BYTES) return refuse("schematic.too_big_to_send");

        int leftOut = written.size() - known.size();
        if (leftOut == 0) say("schematic.loaded", HudModel.Tone.GOOD, number(known.size()));
        else say("schematic.left_out", HudModel.Tone.BAD, number(known.size()), number(leftOut));
        return new SchematicPaste(name, clip, data);
    }

    /** Sends the blocks ahead of the paste. @return what the paste names them by */
    long send() {
        return SchematicUploader.send(SchematicUploads.PASTE, data);
    }

    private static @Nullable SchematicPaste refuse(String key, Object... args) {
        say(key, HudModel.Tone.BAD, args);
        return null;
    }

    private static void say(String key, HudModel.Tone tone, Object... args) {
        EditorSession.say(Component.translatable("shapewright.editor." + key, args), tone);
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }
}
