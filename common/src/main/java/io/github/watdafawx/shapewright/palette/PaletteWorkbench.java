package io.github.watdafawx.shapewright.palette;

import io.github.watdafawx.shapewright.palette.PaletteSuggester.Role;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * The palette generator's state and rules (pure: block ids and colours only, no game classes), behind the Basic view of
 * the palette screen.
 * <p>
 * Six {@link Card}s are shown at once; each holds one block per {@link GenRole}. Generating picks, for a
 * {@link PalettePurpose}, a calm main block (a different look on every card), then the other roles by the
 * 70/20/10 colour rules of {@link PaletteSuggester} (CIELAB), nudged to the purpose's materials. A slot can be
 * <b>locked</b>: it stays through every reroll and the rest is generated to go with it. A {@link Context} says which
 * blocks may be used and, in survival, what the player has: blocks they hold enough of are preferred, partly held
 * ones come next and ones they do not have are a last resort (and flagged by the context's stock check).
 * Every change is undoable and recorded in a history.
 */
public final class PaletteWorkbench {

    public static final int CARDS = 6;
    public static final int SLOTS = GenRole.COUNT;
    /** The history keeps this many snapshots. */
    public static final int HISTORY_MAX = 40;

    /** Cost bonus (CIELAB distance units) for a block with a word the purpose likes for the role. */
    static final double LIKE_BONUS = 18;
    /** Cost for a block with a word that does not belong in the purpose (unless the role likes it). */
    static final double AVOID_PENALTY = 24;
    /** Cost per other card already using the block, so six cards do not all pick the same trim. */
    static final double USED_PENALTY = 9;
    /** A reroll picks among the few best that cost at most this much more than the best. */
    static final double SLACK = 9;
    /** Main blocks of different cards differ by at least this much (CIE76 ΔE) while there are blocks that do. */
    static final double MAIN_APART = 7;
    private static final int KEEP = 4;
    /** Hue turns of the accent: same family, neighbours, opposite. */
    private static final double[] HARMONY_SHIFTS = {0, 0, 28, -28, 180, 150, -150};
    /** The role that anchors a card's colours when it has locks: the first locked one in this order. */
    private static final GenRole[] ANCHOR_ORDER = {GenRole.MAIN, GenRole.FOUNDATION, GenRole.SECONDARY, GenRole.TRIM, GenRole.ACCENT, GenRole.LIGHTING};

    // =========================================================================
    // Data
    // =========================================================================

    /**
     * One palette: a block id per role ({@code ""} for none) and which of them are locked.
     *
     * @param locks bit {@code role.ordinal()} set = that block is locked
     */
    public record Card(List<String> blocks, int locks) {
        public Card {
            List<String> padded = new ArrayList<>(blocks);
            while (padded.size() < SLOTS) padded.add("");
            blocks = List.copyOf(padded.subList(0, SLOTS));
            locks &= (1 << SLOTS) - 1;
        }

        public static Card empty() {
            return new Card(List.of(), 0);
        }

        public String block(GenRole role) {
            return blocks.get(role.ordinal());
        }

        public boolean locked(GenRole role) {
            return (locks & (1 << role.ordinal())) != 0;
        }

        public Card with(GenRole role, String id) {
            List<String> next = new ArrayList<>(blocks);
            next.set(role.ordinal(), id == null ? "" : id);
            return new Card(next, locks);
        }

        public Card toggleLock(GenRole role) {
            return new Card(blocks, locks ^ (1 << role.ordinal()));
        }

        public Card withLocks(int mask) {
            return new Card(blocks, mask);
        }

        public boolean isEmpty() {
            for (String b : blocks) if (!b.isEmpty()) return false;
            return true;
        }

        public int lockCount() {
            return Integer.bitCount(locks);
        }

        /** The non-empty blocks, without repeats, in role order. */
        public List<String> distinctBlocks() {
            return new ArrayList<>(new LinkedHashSet<>(blocks.stream().filter(b -> !b.isEmpty()).toList()));
        }
    }

    /** A saved state: the purpose, the six cards (with their locks) and what made it. */
    public record Snapshot(PalettePurpose purpose, List<Card> cards, String label) {}

    /**
     * What generating may use.
     *
     * @param pool   building blocks (no lights) with their colours
     * @param lights light-emitting blocks, for the lighting role
     * @param rgbOf  colour of a block that is not in the pools (a locked or loaded one)
     * @param have   block id to how many the player has; null when survival is off (stock then plays no part)
     * @param need   how many of a block make it "affordable"
     */
    public record Context(List<Swatch> pool, List<Swatch> lights, ToIntFunction<String> rgbOf,
                          @Nullable Map<String, Integer> have, int need) {

        public static Context empty() {
            return new Context(List.of(), List.of(), id -> 0x808080, null, 1);
        }

        public boolean survival() {
            return have != null;
        }

        public boolean usable() {
            return !pool.isEmpty();
        }

        /** How many of the block the player has; 0 when survival is off or they have none. */
        public int stockOf(String id) {
            return have == null || id == null ? 0 : have.getOrDefault(id, 0);
        }

        /** True when survival is on and the player has fewer of the block than {@code need} (an empty slot is never short). */
        public boolean isShort(String id) {
            return have != null && id != null && !id.isEmpty() && stockOf(id) < Math.max(1, need);
        }

        /** The block's cost in ΔE units: 0 when affordable, more the less is held, most when none is. */
        public double stockPenalty(String id) {
            if (have == null) return 0;
            int h = stockOf(id), n = Math.max(1, need);
            if (h >= n) return 0;
            return h > 0 ? 8 + 14.0 * (1 - (double) h / n) : 42;
        }
    }

    /** A block with its colour worked out once. */
    record Cand(String id, int rgb, double[] lab, double[] lch) {
        static Cand of(String id, int rgb) {
            double[] lab = PaletteSuggester.lab(rgb);
            return new Cand(id, rgb, lab, PaletteSuggester.lch(lab));
        }
    }

    /** The context's blocks as {@link Cand}s. */
    static final class Index {
        final List<Cand> pool = new ArrayList<>();
        final List<Cand> lights = new ArrayList<>();
        private final Map<String, Cand> byId = new HashMap<>();
        private final ToIntFunction<String> rgbOf;

        Index(Context ctx) {
            this.rgbOf = ctx.rgbOf();
            for (Swatch w : ctx.pool()) add(pool, Cand.of(w.id(), w.rgb()));
            for (Swatch w : ctx.lights()) add(lights, Cand.of(w.id(), w.rgb()));
        }

        private void add(List<Cand> into, Cand c) {
            into.add(c);
            byId.putIfAbsent(c.id(), c);
        }

        /** The block's colour data, also for ids outside the pools. */
        Cand get(String id) {
            return byId.computeIfAbsent(id, i -> Cand.of(i, rgbOf.applyAsInt(i)));
        }
    }

    // =========================================================================
    // State
    // =========================================================================

    private PalettePurpose purpose;
    private List<Card> cards = emptyCards();
    private Context ctx = Context.empty();
    private Index index = new Index(ctx);
    private final List<Snapshot> undo = new ArrayList<>();
    private final List<Snapshot> redo = new ArrayList<>();
    private final List<Snapshot> history = new ArrayList<>();
    private final Map<Integer, Integer> similarCursor = new HashMap<>();
    private long baseSeed;
    private int rolls;

    public PaletteWorkbench(PalettePurpose purpose, long seed) {
        this.purpose = purpose;
        this.baseSeed = seed;
    }

    private static List<Card> emptyCards() {
        return Collections.nCopies(CARDS, Card.empty());
    }

    public PalettePurpose purpose() { return purpose; }
    public List<Card> cards() { return cards; }
    public Card card(int i) { return cards.get(i); }
    public Context context() { return ctx; }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }
    public List<Snapshot> history() { return List.copyOf(history); }

    /** True once there are blocks to generate from. */
    public boolean ready() {
        return ctx.usable();
    }

    /** True when any card holds a block. */
    public boolean hasCards() {
        for (Card c : cards) if (!c.isEmpty()) return true;
        return false;
    }

    public void setContext(Context context) {
        this.ctx = context;
        this.index = new Index(context);
    }

    // =========================================================================
    // Generating
    // =========================================================================

    private long nextSeed() {
        long z = baseSeed + (++rolls) * 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Makes all six cards again; locked blocks stay and the rest is generated to go with them. */
    public boolean generateAll(String label) {
        if (!ready()) return false;
        change(label, generate(ctx, index, purpose, cards, nextSeed()));
        return true;
    }

    /** Sets the purpose without generating or recording anything (while there is nothing to generate from yet). */
    public void usePurpose(PalettePurpose next) {
        purpose = next;
    }

    /** The purpose changes the materials; locks stay. */
    public boolean setPurpose(PalettePurpose next, String label) {
        if (!ready()) return false;
        // The undo step is taken before the purpose changes, so undoing brings the old purpose back too
        List<Card> made = generate(ctx, index, next, cards, nextSeed());
        commit(next, label, made, true);
        return true;
    }

    /** Makes one card again (locked blocks stay). */
    public boolean rerollCard(int i, String label) {
        if (!ready() || i < 0 || i >= CARDS) return false;
        List<Card> next = new ArrayList<>(cards);
        Random rng = new Random(nextSeed());
        List<Cand> otherMains = new ArrayList<>();
        Map<String, Integer> used = new HashMap<>();
        for (int j = 0; j < CARDS; j++) {
            if (j == i) continue;
            Card c = cards.get(j);
            if (!c.block(GenRole.MAIN).isEmpty()) otherMains.add(index.get(c.block(GenRole.MAIN)));
            for (String b : c.blocks()) if (!b.isEmpty()) used.merge(b, 1, Integer::sum);
        }
        next.set(i, compose(index, ctx, purpose, cards.get(i), otherMains, used, rng));
        change(label, next);
        return true;
    }

    /** Toggles a lock; locks are part of the state but not an undo step of their own. */
    public boolean toggleLock(int card, GenRole role) {
        Card c = cards.get(card);
        if (c.block(role).isEmpty()) return false;
        List<Card> next = new ArrayList<>(cards);
        next.set(card, c.toggleLock(role));
        cards = List.copyOf(next);
        return true;
    }

    public int lockCount() {
        int n = 0;
        for (Card c : cards) n += c.lockCount();
        return n;
    }

    public void clearLocks() {
        List<Card> next = new ArrayList<>();
        for (Card c : cards) next.add(c.withLocks(0));
        cards = List.copyOf(next);
    }

    /**
     * Swaps the block for the next similar one that goes with the card (see {@link #similar}); a locked block is
     * left alone. Asking again takes the next best.
     *
     * @return the new block, or null when it is locked or nothing similar fits
     */
    public @Nullable String replaceSimilar(int card, GenRole role) {
        Card c = cards.get(card);
        if (c.locked(role) || c.block(role).isEmpty() || !ready()) return null;
        List<String> options = similar(ctx, index, purpose, c, role, 24);
        if (options.isEmpty()) return null;
        int key = card * SLOTS + role.ordinal();
        int at = similarCursor.merge(key, 1, Integer::sum) - 1;
        String id = options.get(Math.floorMod(at, options.size()));
        List<Card> next = new ArrayList<>(cards);
        next.set(card, c.with(role, id));
        change("similar:" + role.key(), next, false);
        return id;
    }

    /** Swaps every unlocked block the player is short of for the nearest one they have enough of; returns how many. */
    public int swapMissing(int card) {
        if (!ready() || !ctx.survival()) return 0;
        Card before = cards.get(card);
        Card after = swapMissing(ctx, index, purpose, before);
        int swapped = 0;
        for (GenRole r : GenRole.values()) if (!before.block(r).equals(after.block(r))) swapped++;
        if (swapped > 0) {
            List<Card> next = new ArrayList<>(cards);
            next.set(card, after);
            change("swap_missing", next, false);
        }
        return swapped;
    }

    /** Card {@code i} becomes the first card and the other five are variations of it (locks kept; the main block stays). */
    public boolean variationsOf(int i) {
        if (!ready() || cards.get(i).isEmpty()) return false;
        Card base = cards.get(i);
        List<Card> next = new ArrayList<>();
        next.add(base);
        next.addAll(variations(ctx, index, purpose, base, CARDS - 1));
        change("variations", next);
        return true;
    }

    /** Puts a saved palette on a card (unlocked). */
    public void loadCard(int card, List<String> blocks, String label) {
        List<Card> next = new ArrayList<>(cards);
        next.set(card, new Card(blocks, 0));
        change(label, next);
    }

    // =========================================================================
    // Undo, redo, history
    // =========================================================================

    private void change(String label, List<Card> next) {
        change(label, next, true);
    }

    private void change(String label, List<Card> next, boolean resetCursors) {
        commit(purpose, label, next, resetCursors);
    }

    /** One undo step: what is shown now is kept, then the purpose and cards are replaced. */
    private void commit(PalettePurpose nextPurpose, String label, List<Card> next, boolean resetCursors) {
        undo.add(snapshot("")); // the label of an undo step does not matter
        if (undo.size() > HISTORY_MAX) undo.removeFirst();
        redo.clear();
        purpose = nextPurpose;
        cards = List.copyOf(next);
        if (resetCursors) similarCursor.clear();
        remember(label);
    }

    private Snapshot snapshot(String label) {
        return new Snapshot(purpose, cards, label);
    }

    private void remember(String label) {
        if (!history.isEmpty() && history.getLast().cards().equals(cards)) return;
        history.add(snapshot(label));
        if (history.size() > HISTORY_MAX) history.removeFirst();
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.add(snapshot(""));
        Snapshot s = undo.removeLast();
        purpose = s.purpose();
        cards = s.cards();
        similarCursor.clear();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.add(snapshot(""));
        Snapshot s = redo.removeLast();
        purpose = s.purpose();
        cards = s.cards();
        similarCursor.clear();
        return true;
    }

    /** Goes back to a history entry (undoable); locks of the entry come back with it. */
    public boolean restore(int historyIndex) {
        if (historyIndex < 0 || historyIndex >= history.size()) return false;
        Snapshot s = history.get(historyIndex);
        undo.add(snapshot(""));
        if (undo.size() > HISTORY_MAX) undo.removeFirst();
        redo.clear();
        purpose = s.purpose();
        cards = s.cards();
        similarCursor.clear();
        return true;
    }

    // =========================================================================
    // Pure rules (static, for tests)
    // =========================================================================

    /** All six cards again from {@code seed}: locks stay, mains differ from card to card. */
    public static List<Card> generate(Context ctx, PalettePurpose purpose, List<Card> current, long seed) {
        return generate(ctx, new Index(ctx), purpose, current, seed);
    }

    static List<Card> generate(Context ctx, Index idx, PalettePurpose purpose, List<Card> current, long seed) {
        Random rng = new Random(seed);
        List<Card> out = new ArrayList<>();
        Map<String, Integer> used = new HashMap<>();
        List<Cand> chosenMains = new ArrayList<>();
        for (int i = 0; i < CARDS; i++) {
            Card cur = i < current.size() ? current.get(i) : Card.empty();
            // Mains to keep apart from: the ones already chosen and the locked ones still to come
            List<Cand> apart = new ArrayList<>(chosenMains);
            for (int j = i + 1; j < CARDS && j < current.size(); j++) {
                Card later = current.get(j);
                if (later.locked(GenRole.MAIN) && !later.block(GenRole.MAIN).isEmpty()) apart.add(idx.get(later.block(GenRole.MAIN)));
            }
            Card made = compose(idx, ctx, purpose, cur, apart, used, rng);
            out.add(made);
            if (!made.block(GenRole.MAIN).isEmpty()) chosenMains.add(idx.get(made.block(GenRole.MAIN)));
            for (String b : made.blocks()) if (!b.isEmpty()) used.merge(b, 1, Integer::sum);
        }
        return out;
    }

    /**
     * One card: locked slots kept, the main block chosen for the purpose (and to go with any locked block), then the
     * other roles chosen around it. A slot nothing fits keeps its current block.
     */
    static Card compose(Index idx, Context ctx, PalettePurpose purpose, Card cur, List<Cand> otherMains,
                        Map<String, Integer> used, Random rng) {
        String[] out = cur.blocks().toArray(new String[0]);
        Cand[] slot = new Cand[SLOTS];
        List<Cand> picked = new ArrayList<>();
        for (GenRole r : GenRole.values()) {
            String id = cur.block(r);
            if (cur.locked(r) && !id.isEmpty()) {
                slot[r.ordinal()] = idx.get(id);
                picked.add(slot[r.ordinal()]);
            }
        }
        Cand anchor = null;
        for (GenRole r : ANCHOR_ORDER) if (anchor == null) anchor = slot[r.ordinal()];

        int main = GenRole.MAIN.ordinal();
        if (slot[main] == null) {
            slot[main] = pickMain(idx, ctx, purpose, anchor, picked, otherMains, rng);
            if (slot[main] != null) picked.add(slot[main]);
        }
        if (slot[main] == null) return cur;
        Cand m = slot[main];
        double[] mainLch = m.lch();
        double shift = HARMONY_SHIFTS[rng.nextInt(HARMONY_SHIFTS.length)];

        int f = GenRole.FOUNDATION.ordinal();
        if (slot[f] == null) {
            double fl = mainLch[0] >= 45 ? mainLch[0] - 24 : Math.max(8, mainLch[0] - 9);
            slot[f] = pickRole(GenRole.FOUNDATION, new double[]{fl, Math.min(mainLch[1] * 0.9, 9), mainLch[2]}, mainLch,
                    idx.pool, picked, m.id(), purpose, ctx, used, rng);
            if (slot[f] != null) picked.add(slot[f]);
        }
        int s = GenRole.SECONDARY.ordinal();
        if (slot[s] == null) {
            slot[s] = pickRole(GenRole.SECONDARY, PaletteSuggester.roleTarget(Role.SECONDARY, mainLch, 0), mainLch,
                    idx.pool, picked, m.id(), purpose, ctx, used, rng);
            if (slot[s] != null) picked.add(slot[s]);
        }
        int t = GenRole.TRIM.ordinal();
        if (slot[t] == null) {
            // The trim contrasts with the main block, the field it frames
            slot[t] = pickRole(GenRole.TRIM, PaletteSuggester.roleTarget(Role.TRIM, mainLch, 0), mainLch,
                    idx.pool, picked, m.id(), purpose, ctx, used, rng);
            if (slot[t] != null) picked.add(slot[t]);
        }
        int a = GenRole.ACCENT.ordinal();
        if (slot[a] == null) {
            slot[a] = pickRole(GenRole.ACCENT, PaletteSuggester.roleTarget(Role.ACCENT, mainLch, shift), mainLch,
                    idx.pool, picked, m.id(), purpose, ctx, used, rng);
            if (slot[a] != null) picked.add(slot[a]);
        }
        int l = GenRole.LIGHTING.ordinal();
        if (slot[l] == null) {
            double hue = slot[a] != null && slot[a].lch()[1] >= 20 ? slot[a].lch()[2] : 75;
            slot[l] = pickRole(GenRole.LIGHTING, new double[]{82, 45, hue}, mainLch,
                    idx.lights, picked, m.id(), purpose, ctx, used, rng);
            if (slot[l] != null) picked.add(slot[l]);
        }
        for (GenRole r : GenRole.values()) {
            if (cur.locked(r) && !cur.block(r).isEmpty()) continue;
            Cand c = slot[r.ordinal()];
            if (c != null) out[r.ordinal()] = c.id();
        }
        return new Card(Arrays.asList(out), cur.locks());
    }

    /**
     * The main block. Strict first: a block the purpose likes, calm enough, apart from the other cards' mains; then
     * looser until something fits. With nothing locked it is a random one of those (so every reroll is new); with a
     * locked block it is the one nearest a calm base of that block's colour.
     */
    private static @Nullable Cand pickMain(Index idx, Context ctx, PalettePurpose purpose, @Nullable Cand anchor,
                                           List<Cand> picked, List<Cand> otherMains, Random rng) {
        // In survival what the player holds beats what the purpose likes: blocks held in the wanted amount, then any held, then all
        for (int stock = 0; stock < (ctx.survival() ? 3 : 1); stock++) {
            for (int tier = 0; tier < 8; tier++) {
                List<Cand> ok = new ArrayList<>();
                for (Cand c : idx.pool) {
                    if (!distinct(c, picked)) continue;
                    int have = ctx.stockOf(c.id());
                    if (stock == 0 && ctx.survival() && have < Math.max(1, ctx.need())) continue;
                    if (stock == 1 && have < 1) continue;
                    boolean liked = purpose.likes(GenRole.MAIN, c.id());
                    boolean calm = c.lch()[1] <= purpose.mainMaxChroma && c.lch()[0] >= purpose.mainMinL && c.lch()[0] <= purpose.mainMaxL;
                    boolean fine = switch (tier) {
                        case 0 -> liked && calm && !purpose.avoids(c.id()) && apart(c, otherMains, MAIN_APART);
                        case 1 -> liked && calm && !purpose.avoids(c.id()) && apart(c, otherMains, PaletteSuggester.MIN_DIFFERENCE);
                        case 2 -> liked && calm && !purpose.avoids(c.id()) && apart(c, otherMains, 0.01);
                        case 3 -> calm && !purpose.avoids(c.id()) && apart(c, otherMains, MAIN_APART);
                        case 4 -> calm && apart(c, otherMains, PaletteSuggester.MIN_DIFFERENCE);
                        case 5 -> calm && apart(c, otherMains, 0.01);
                        case 6 -> apart(c, otherMains, PaletteSuggester.MIN_DIFFERENCE);
                        default -> true;
                    };
                    if (fine) ok.add(c);
                }
                if (ok.isEmpty()) continue;
                if (anchor == null) return ok.get(rng.nextInt(ok.size()));
                double[] target = PaletteSuggester.labOf(PaletteSuggester.roleTarget(Role.BASE, anchor.lch(), 0));
                List<Scored> scored = new ArrayList<>();
                for (Cand c : ok) {
                    scored.add(new Scored(c, PaletteSuggester.distance(target, c.lab())
                            - PaletteSuggester.familyBonus(anchor.id(), c.id()) + ctx.stockPenalty(c.id())));
                }
                return choose(scored, rng);
            }
        }
        return null;
    }

    private static @Nullable Cand pickRole(GenRole role, double[] targetLch, double[] mainLch, List<Cand> pool, List<Cand> picked,
                                           String anchorId, PalettePurpose purpose, Context ctx, Map<String, Integer> used, Random rng) {
        double[] target = PaletteSuggester.labOf(targetLch);
        List<Scored> scored = new ArrayList<>();
        for (Cand c : pool) {
            if (!distinct(c, picked)) continue;
            double cost = PaletteSuggester.distance(target, c.lab()) + penalty(role, c.lab(), mainLch[0], mainLch[1])
                    - PaletteSuggester.familyBonus(anchorId, c.id()) + preference(purpose, role, c.id())
                    + USED_PENALTY * Math.min(3, used.getOrDefault(c.id(), 0)) + ctx.stockPenalty(c.id());
            scored.add(new Scored(c, cost));
        }
        return choose(scored, rng);
    }

    /** Cost of a block's name for a role: a bonus for what the purpose likes, a penalty for what does not belong. */
    static double preference(PalettePurpose purpose, GenRole role, String id) {
        // A light is chosen for its mood first (there are only a few): a cool froglight does not belong in a castle
        double weight = role == GenRole.LIGHTING ? 2.5 : 1;
        if (purpose.likes(role, id)) return -LIKE_BONUS * weight;
        return purpose.avoids(id) ? AVOID_PENALTY * weight : 0;
    }

    /** How far a colour strays from its role's discipline, in ΔE units (0 when it fits). */
    static double penalty(GenRole role, double[] lab, double refL, double refC) {
        double c = Math.hypot(lab[1], lab[2]);
        return switch (role) {
            // Low in chroma and darker than the main block (unless that is already dark)
            case FOUNDATION -> Math.max(0, c - 16) * 1.5 + (refL >= 28 ? Math.max(0, 10 - (refL - lab[0])) * 1.6 : 0);
            case MAIN -> PaletteSuggester.rolePenalty(Role.BASE, lab, refL);
            case SECONDARY -> PaletteSuggester.rolePenalty(Role.SECONDARY, lab, refL);
            case TRIM -> PaletteSuggester.rolePenalty(Role.TRIM, lab, refL);
            // Livelier than the field it accents, and a real colour even on a lively field
            case ACCENT -> PaletteSuggester.rolePenalty(Role.ACCENT, lab, refL) + Math.max(0, 28 - c) * 1.5 + Math.max(0, refC + 8 - c) * 1.5;
            case LIGHTING -> 0;
        };
    }

    private record Scored(Cand cand, double cost) {}

    /** One of the few cheapest (weighted toward the cheapest), never one costing much more than the best. */
    private static @Nullable Cand choose(List<Scored> all, Random rng) {
        if (all.isEmpty()) return null;
        all.sort(Comparator.comparingDouble(Scored::cost));
        double best = all.getFirst().cost();
        List<Scored> top = new ArrayList<>();
        for (int i = 0; i < Math.min(KEEP, all.size()); i++) {
            if (all.get(i).cost() > best + SLACK) break;
            top.add(all.get(i));
        }
        double total = 0;
        for (int i = 0; i < top.size(); i++) total += 1.0 / (i + 1);
        double r = rng.nextDouble() * total;
        for (int i = 0; i < top.size(); i++) {
            r -= 1.0 / (i + 1);
            if (r <= 0) return top.get(i).cand();
        }
        return top.getLast().cand();
    }

    /** Not a block already in the card and not nearly the colour of one. */
    private static boolean distinct(Cand c, List<Cand> picked) {
        for (Cand p : picked) {
            if (p.id().equals(c.id()) || PaletteSuggester.distance(c.lab(), p.lab()) < PaletteSuggester.MIN_DIFFERENCE) return false;
        }
        return true;
    }

    private static boolean apart(Cand c, List<Cand> others, double minDistance) {
        for (Cand o : others) {
            if (o.id().equals(c.id()) || PaletteSuggester.distance(c.lab(), o.lab()) < minDistance) return false;
        }
        return true;
    }


    // ---- similar blocks --------------------------------------------------------

    /**
     * Blocks that can stand in for the card's block of a role, best first: close in colour, of the same material
     * family, role-compatible (a calm main block, lights only for lighting, a trim that still contrasts), not
     * already used or near-identical to another block of the card, and, in survival, stocked.
     */
    public static List<String> similar(Context ctx, PalettePurpose purpose, Card card, GenRole role, int limit) {
        return similar(ctx, new Index(ctx), purpose, card, role, limit);
    }

    static List<String> similar(Context ctx, Index idx, PalettePurpose purpose, Card card, GenRole role, int limit) {
        String curId = card.block(role);
        if (curId.isEmpty()) return List.of();
        Cand cur = idx.get(curId);
        List<Cand> others = new ArrayList<>();
        for (GenRole r : GenRole.values()) if (r != role && !card.block(r).isEmpty()) others.add(idx.get(card.block(r)));
        String mainId = card.block(GenRole.MAIN);
        double[] ref = !mainId.isEmpty() && role != GenRole.MAIN ? idx.get(mainId).lch() : cur.lch();
        List<Scored> scored = new ArrayList<>();
        for (Cand c : role == GenRole.LIGHTING ? idx.lights : idx.pool) {
            if (c.id().equals(curId) || !distinct(c, others)) continue;
            if (role == GenRole.MAIN && c.lch()[1] > purpose.mainMaxChroma + 8) continue;
            double cost = PaletteSuggester.distance(cur.lab(), c.lab()) + 0.5 * penalty(role, c.lab(), ref[0], ref[1])
                    - PaletteSuggester.familyBonus(curId, c.id()) + 0.5 * preference(purpose, role, c.id()) + ctx.stockPenalty(c.id());
            scored.add(new Scored(c, cost));
        }
        scored.sort(Comparator.comparingDouble(Scored::cost));
        List<String> out = new ArrayList<>();
        for (Scored s : scored) {
            if (out.size() >= limit) break;
            out.add(s.cand().id());
        }
        return out;
    }

    /** Swaps each unlocked block the player is short of for the best similar block they have enough of. */
    public static Card swapMissing(Context ctx, PalettePurpose purpose, Card card) {
        return swapMissing(ctx, new Index(ctx), purpose, card);
    }

    static Card swapMissing(Context ctx, Index idx, PalettePurpose purpose, Card card) {
        Card out = card;
        for (GenRole r : GenRole.values()) {
            if (out.locked(r) || !ctx.isShort(out.block(r))) continue;
            for (String id : similar(ctx, idx, purpose, out, r, 60)) {
                if (ctx.stockOf(id) >= Math.max(1, ctx.need())) {
                    out = out.with(r, id);
                    break;
                }
            }
        }
        return out;
    }

    /**
     * {@code count} variations of a card: the main block and every locked block stay, each other block takes one of
     * its similar blocks, a different one on each variation.
     */
    public static List<Card> variations(Context ctx, PalettePurpose purpose, Card base, int count) {
        return variations(ctx, new Index(ctx), purpose, base, count);
    }

    static List<Card> variations(Context ctx, Index idx, PalettePurpose purpose, Card base, int count) {
        Map<GenRole, List<String>> options = new HashMap<>();
        for (GenRole r : GenRole.values()) {
            if (r != GenRole.MAIN && !base.locked(r)) options.put(r, similar(ctx, idx, purpose, base, r, 12));
        }
        List<Card> out = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            Card v = base;
            for (GenRole r : GenRole.values()) {
                List<String> o = options.get(r);
                if (o == null || o.isEmpty()) continue;
                String pick = o.get((k + r.ordinal()) % o.size());
                boolean taken = false;
                for (GenRole other : GenRole.values()) if (other != r && v.block(other).equals(pick)) taken = true;
                if (!taken) v = v.with(r, pick);
            }
            out.add(v);
        }
        return out;
    }

    // =========================================================================
    // Using a card
    // =========================================================================

    /** Parts of 16 each role gets in a mixed (random or noise) palette. */
    private static final int[] MIX_WEIGHTS = {2, 6, 4, 2, 1, 1};

    /**
     * The block ids a palette of this card builds with. A mixed pattern (random, noise) weighs the roles (main 6,
     * secondary 4, foundation 2, trim 2, accent 1, lights 1 of at most 16); patterns that run through the list in
     * order take the plinth to the cornice (foundation, main, secondary, trim), and checker and rings the field
     * (main, secondary, trim). Lights are left out unless {@code includeLights}.
     */
    public static List<String> blockIds(Card card, PalettePattern pattern, boolean includeLights) {
        List<String> out = new ArrayList<>();
        switch (pattern) {
            case GRADIENT, NOISY_GRADIENT, LAYERS -> addAll(out, card, GenRole.FOUNDATION, GenRole.MAIN, GenRole.SECONDARY, GenRole.TRIM);
            case CHECKER, RINGS -> addAll(out, card, GenRole.MAIN, GenRole.SECONDARY, GenRole.TRIM);
            default -> {
                for (GenRole r : GenRole.values()) {
                    if (r == GenRole.LIGHTING && !includeLights) continue;
                    String id = card.block(r);
                    if (id.isEmpty()) continue;
                    for (int i = 0; i < MIX_WEIGHTS[r.ordinal()]; i++) out.add(id);
                }
            }
        }
        if (out.isEmpty()) {
            String any = card.distinctBlocks().isEmpty() ? "" : card.distinctBlocks().getFirst();
            if (!any.isEmpty()) out.add(any);
        }
        return out;
    }

    private static void addAll(List<String> out, Card card, GenRole... roles) {
        for (GenRole r : roles) if (!card.block(r).isEmpty()) out.add(card.block(r));
    }

    /**
     * The five blocks the floor designer takes, in its slot order (base, primary, secondary, trim, light): the main
     * block as base, the foundation as primary (a darker partner for patterns), then secondary and trim, and the
     * lighting block (the accent, then the main block, when there is no light). A missing block is the main block.
     * The accent is not carried over: the designer has no slot for it.
     */
    public static String[] floorSlots(Card card) {
        String main = card.block(GenRole.MAIN);
        if (main.isEmpty()) {
            List<String> any = card.distinctBlocks();
            main = any.isEmpty() ? "" : any.getFirst();
        }
        String light = card.block(GenRole.LIGHTING);
        if (light.isEmpty()) light = card.block(GenRole.ACCENT);
        return new String[]{
                main,
                orElse(card.block(GenRole.FOUNDATION), main),
                orElse(card.block(GenRole.SECONDARY), main),
                orElse(card.block(GenRole.TRIM), main),
                orElse(light, main)};
    }

    private static String orElse(String id, String fallback) {
        return id.isEmpty() ? fallback : id;
    }

    /** The distinct block ids of all cards (for lookups). */
    public static Set<String> allIds(List<Card> cards) {
        Set<String> out = new HashSet<>();
        for (Card c : cards) out.addAll(c.distinctBlocks());
        return out;
    }
}
