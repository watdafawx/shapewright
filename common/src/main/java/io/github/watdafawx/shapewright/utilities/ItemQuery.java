package io.github.watdafawx.shapewright.utilities;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * A search typed the way JEI's search bar reads it: words must all match, {@code |} separates alternatives, a leading
 * {@code -} excludes, {@code "two words"} stays together. A word matches the name or the tooltip; a prefix asks for
 * something else: {@code @} mod, {@code #} tag, {@code $} tooltip, {@code &} id, {@code %} creative tab.
 */
public final class ItemQuery {

    public enum Field { NAME, MOD, TAG, TOOLTIP, ID, TAB }

    private record Term(Field field, boolean anyText, String text, boolean excluded) {}

    private final List<List<Term>> alternatives;

    private ItemQuery(List<List<Term>> alternatives) {
        this.alternatives = alternatives;
    }

    public static ItemQuery parse(String input) {
        List<List<Term>> alternatives = new ArrayList<>();
        List<Term> terms = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i <= input.length(); i++) {
            char c = i < input.length() ? input.charAt(i) : '|';
            boolean end = i == input.length();
            if (c == '"') {
                quoted = !quoted;
            } else if (end || !quoted && (c == ' ' || c == '|')) {
                addTerm(terms, word.toString());
                word.setLength(0);
                if (c == '|' && !terms.isEmpty()) {
                    alternatives.add(terms);
                    terms = new ArrayList<>();
                }
            } else {
                word.append(c);
            }
        }
        return new ItemQuery(alternatives);
    }

    private static void addTerm(List<Term> terms, String word) {
        boolean excluded = word.startsWith("-");
        if (excluded) word = word.substring(1);
        if (word.isEmpty()) return;
        Field field = switch (word.charAt(0)) {
            case '@' -> Field.MOD;
            case '#' -> Field.TAG;
            case '$' -> Field.TOOLTIP;
            case '&' -> Field.ID;
            case '%' -> Field.TAB;
            default -> null;
        };
        String text = (field == null ? word : word.substring(1)).toLowerCase(Locale.ROOT);
        if (text.isEmpty()) return; // a prefix still being typed filters nothing
        terms.add(new Term(field == null ? Field.NAME : field, field == null, text, excluded));
    }

    /** Nothing to search for: everything matches. */
    public boolean isEmpty() {
        return this.alternatives.isEmpty();
    }

    /**
     * @param texts the lower-case text of one field of the thing being searched; asked only for the fields the query
     *              needs, so expensive ones (tooltips) can be worked out on demand
     */
    public boolean matches(Function<Field, String> texts) {
        if (isEmpty()) return true;
        for (List<Term> terms : this.alternatives) {
            if (terms.stream().allMatch(t -> t.excluded != contains(t, texts))) return true;
        }
        return false;
    }

    private static boolean contains(Term term, Function<Field, String> texts) {
        return texts.apply(term.field).contains(term.text)
                || term.anyText && texts.apply(Field.TOOLTIP).contains(term.text);
    }
}
