package io.github.watdafawx.shapewright.shape;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Small math expression parser for the Equation shape. Variables x, y, z; constants pi, tau, e;
 * operators + - * / ^ (right associative), implicit multiplication ({@code 2x}, {@code 2sin(x)}, {@code (x)(y)}),
 * absolute value bars, common functions. One optional relation ({@code =}, {@code <}, {@code >}, {@code <=}, {@code >=}).
 * <p>
 * Idea and syntax follow the equation input of the MIT-licensed curvegen mod (Neil-001); this is a fresh implementation.
 */
public final class Expr {

    /** A compiled expression. NaN means undefined at that point. */
    @FunctionalInterface
    public interface Fn {
        double eval(double x, double y, double z);
    }

    /**
     * @param diff lhs - rhs: zero on the curve, negative on the "lhs below rhs" side. With no relation the text is
     *             read as {@code dependent = text}.
     * @param rhs  the right-hand side alone (the whole text when there is no relation or the left side is just y / z)
     * @param relation "" (none), "=", "&lt;" or "&gt;" (inclusive forms map to the same)
     */
    public record Parsed(Fn diff, Fn rhs, String relation) {}

    public static final class ParseException extends Exception {
        public ParseException(String message) { super(message); }
    }

    private static final Set<String> FUNCTIONS = Set.of("sin", "cos", "tan", "asin", "acos", "atan", "sinh", "cosh", "tanh",
            "sqrt", "cbrt", "abs", "exp", "ln", "log", "floor", "ceil", "round", "sign", "mod", "min", "max", "atan2", "pow", "noise", "hash");
    private static final Set<String> NAMES = Set.of("pi", "tau", "e", "x", "y", "z");

    private final String s;
    private int pos;
    private final boolean dependentIsZ;

    private Expr(String s, boolean dependentIsZ) {
        this.s = s;
        this.dependentIsZ = dependentIsZ;
    }

    /** @param dependentIsZ whether a bare expression means {@code z = ...} (surface) rather than {@code y = ...} */
    public static Parsed parse(String src, boolean dependentIsZ) throws ParseException {
        String t = normalize(src);
        if (t.isBlank()) throw new ParseException("empty");
        int cut = -1, len = 1;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '=' || c == '<' || c == '>') {
                cut = i;
                if (i + 1 < t.length() && t.charAt(i + 1) == '=') len = 2;
                break;
            }
        }
        String relation = "";
        Fn lhs, rhs;
        if (cut < 0) {
            rhs = new Expr(t, dependentIsZ).whole();
            Fn r = rhs;
            lhs = dependentIsZ ? (x, y, z) -> z : (x, y, z) -> y;
            Fn d = (x, y, z) -> lhs.eval(x, y, z) - r.eval(x, y, z);
            return new Parsed(d, rhs, "");
        }
        char op = t.charAt(cut);
        relation = op == '=' ? "=" : String.valueOf(op);
        lhs = new Expr(t.substring(0, cut), dependentIsZ).whole();
        rhs = new Expr(t.substring(cut + len), dependentIsZ).whole();
        Fn l = lhs, r = rhs;
        return new Parsed((x, y, z) -> l.eval(x, y, z) - r.eval(x, y, z), rhs, relation);
    }

    private static String normalize(String src) {
        return src.toLowerCase(Locale.ROOT)
                .replace('−', '-').replace('–', '-').replace('×', '*').replace('·', '*')
                .replace('÷', '/').replace("≤", "<=").replace("≥", ">=").replace("π", "pi")
                .replace("²", "^2").replace("³", "^3").replace('[', '(').replace(']', ')').replace(" ", "");
    }

    private Fn whole() throws ParseException {
        Fn f = expr();
        if (pos != s.length()) throw new ParseException("unexpected '" + s.charAt(pos) + "'");
        return f;
    }

    private boolean at(char c) { return pos < s.length() && s.charAt(pos) == c; }

    private Fn expr() throws ParseException {
        Fn a = term();
        while (at('+') || at('-')) {
            char o = s.charAt(pos++);
            Fn l = a, r = term();
            a = o == '+' ? (x, y, z) -> l.eval(x, y, z) + r.eval(x, y, z) : (x, y, z) -> l.eval(x, y, z) - r.eval(x, y, z);
        }
        return a;
    }

    private boolean startsPrimary() {
        if (pos >= s.length()) return false;
        char c = s.charAt(pos);
        return Character.isLetterOrDigit(c) || c == '.' || c == '(' || c == '|';
    }

    private Fn term() throws ParseException {
        Fn a = unary();
        while (true) {
            if (at('*') || at('/')) {
                char o = s.charAt(pos++);
                Fn l = a, r = unary();
                a = o == '*' ? (x, y, z) -> l.eval(x, y, z) * r.eval(x, y, z) : (x, y, z) -> l.eval(x, y, z) / r.eval(x, y, z);
            } else if (startsPrimary() && !at('|')) {
                Fn l = a, r = power();
                a = (x, y, z) -> l.eval(x, y, z) * r.eval(x, y, z);
            } else {
                return a;
            }
        }
    }

    private Fn unary() throws ParseException {
        if (at('-')) { pos++; Fn f = unary(); return (x, y, z) -> -f.eval(x, y, z); }
        if (at('+')) { pos++; return unary(); }
        return power();
    }

    private Fn power() throws ParseException {
        Fn base = primary();
        if (at('^')) {
            pos++;
            Fn e = unary();
            return (x, y, z) -> Math.pow(base.eval(x, y, z), e.eval(x, y, z));
        }
        return base;
    }

    private Fn primary() throws ParseException {
        if (pos >= s.length()) throw new ParseException("unexpected end");
        char c = s.charAt(pos);
        if (Character.isDigit(c) || c == '.') return number();
        if (c == '(') {
            pos++;
            Fn f = expr();
            if (!at(')')) throw new ParseException("missing )");
            pos++;
            return f;
        }
        if (c == '|') {
            pos++;
            Fn f = expr();
            if (!at('|')) throw new ParseException("missing |");
            pos++;
            return (x, y, z) -> Math.abs(f.eval(x, y, z));
        }
        if (Character.isLetter(c)) return word();
        throw new ParseException("unexpected '" + c + "'");
    }

    private Fn number() throws ParseException {
        int start = pos;
        while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
        // exponent only when digits follow, so "2e" stays 2 * e
        if (at('e') && pos + 1 < s.length() && (Character.isDigit(s.charAt(pos + 1))
                || ((s.charAt(pos + 1) == '-' || s.charAt(pos + 1) == '+') && pos + 2 < s.length() && Character.isDigit(s.charAt(pos + 2))))) {
            pos += 2;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
        }
        try {
            double v = Double.parseDouble(s.substring(start, pos));
            return (x, y, z) -> v;
        } catch (NumberFormatException e) {
            throw new ParseException("bad number");
        }
    }

    /** A name or function, longest known prefix of the letter run first, so {@code xy} is x times y. */
    private Fn word() throws ParseException {
        int end = pos;
        while (end < s.length() && Character.isLetter(s.charAt(end))) end++;
        // atan2 is the one function name with a digit in it
        if (s.startsWith("atan2", pos)) {
            pos += 5;
            return function("atan2");
        }
        String run = s.substring(pos, end);
        for (int n = run.length(); n >= 1; n--) {
            String name = run.substring(0, n);
            if (FUNCTIONS.contains(name)) {
                pos += n;
                return function(name);
            }
            if (NAMES.contains(name)) {
                pos += n;
                return switch (name) {
                    case "pi" -> (x, y, z) -> Math.PI;
                    case "tau" -> (x, y, z) -> Math.PI * 2;
                    case "e" -> (x, y, z) -> Math.E;
                    case "x" -> (x, y, z) -> x;
                    case "y" -> (x, y, z) -> y;
                    default -> (x, y, z) -> z;
                };
            }
        }
        throw new ParseException("unknown '" + run + "'");
    }

    /** Deterministic pseudo-random value in [0, 1) for an integer lattice point. */
    static double hash01(double ix, double iy, double iz) {
        long h = (long) ix * 374761393L + (long) iy * 668265263L + (long) iz * 2147483647L + 1274126177L;
        h = (h ^ (h >>> 13)) * 1274126177L;
        h ^= h >>> 16;
        return (h & 0xFFFFFFL) / (double) 0x1000000L;
    }

    /** Smooth value noise in [-1, 1], trilinear over a smoothstepped lattice. */
    static double valueNoise(double x, double y, double z) {
        if (Double.isNaN(x) || Double.isNaN(y) || Double.isNaN(z) || Double.isInfinite(x) || Double.isInfinite(y) || Double.isInfinite(z))
            return Double.NaN;
        double fx = Math.floor(x), fy = Math.floor(y), fz = Math.floor(z);
        double tx = smooth(x - fx), ty = smooth(y - fy), tz = smooth(z - fz);
        double sum = 0;
        for (int i = 0; i < 2; i++)
            for (int j = 0; j < 2; j++)
                for (int k = 0; k < 2; k++) {
                    double w = (i == 0 ? 1 - tx : tx) * (j == 0 ? 1 - ty : ty) * (k == 0 ? 1 - tz : tz);
                    sum += w * hash01(fx + i, fy + j, fz + k);
                }
        return sum * 2 - 1;
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private Fn function(String name) throws ParseException {
        List<Fn> args = new ArrayList<>();
        if (at('(')) {
            pos++;
            args.add(expr());
            while (at(',')) { pos++; args.add(expr()); }
            if (!at(')')) throw new ParseException("missing )");
            pos++;
        } else {
            if (!startsPrimary() && !at('-')) throw new ParseException(name + " needs a value");
            args.add(at('-') ? unary() : power());
        }
        boolean two = name.equals("mod") || name.equals("atan2") || name.equals("pow");
        boolean variadic = name.equals("min") || name.equals("max");
        boolean noise = name.equals("noise");
        if (noise ? args.isEmpty() || args.size() > 3 : variadic ? args.isEmpty() : args.size() != (two ? 2 : 1))
            throw new ParseException(name + " has the wrong number of values");
        Fn a = args.get(0), b = args.size() > 1 ? args.get(1) : null;
        Fn c3 = args.size() > 2 ? args.get(2) : (x, y, z) -> 0;
        return switch (name) {
            case "noise" -> {
                Fn bb = b != null ? b : (x, y, z) -> 0;
                yield (x, y, z) -> valueNoise(a.eval(x, y, z), bb.eval(x, y, z), c3.eval(x, y, z));
            }
            case "hash" -> (x, y, z) -> hash01(Math.floor(a.eval(x, y, z)), 0, 0);
            case "sin" -> (x, y, z) -> Math.sin(a.eval(x, y, z));
            case "cos" -> (x, y, z) -> Math.cos(a.eval(x, y, z));
            case "tan" -> (x, y, z) -> Math.tan(a.eval(x, y, z));
            case "asin" -> (x, y, z) -> Math.asin(a.eval(x, y, z));
            case "acos" -> (x, y, z) -> Math.acos(a.eval(x, y, z));
            case "atan" -> (x, y, z) -> Math.atan(a.eval(x, y, z));
            case "sinh" -> (x, y, z) -> Math.sinh(a.eval(x, y, z));
            case "cosh" -> (x, y, z) -> Math.cosh(a.eval(x, y, z));
            case "tanh" -> (x, y, z) -> Math.tanh(a.eval(x, y, z));
            case "sqrt" -> (x, y, z) -> Math.sqrt(a.eval(x, y, z));
            case "cbrt" -> (x, y, z) -> Math.cbrt(a.eval(x, y, z));
            case "abs" -> (x, y, z) -> Math.abs(a.eval(x, y, z));
            case "exp" -> (x, y, z) -> Math.exp(a.eval(x, y, z));
            case "ln" -> (x, y, z) -> Math.log(a.eval(x, y, z));
            case "log" -> (x, y, z) -> Math.log10(a.eval(x, y, z));
            case "floor" -> (x, y, z) -> Math.floor(a.eval(x, y, z));
            case "ceil" -> (x, y, z) -> Math.ceil(a.eval(x, y, z));
            case "round" -> (x, y, z) -> Math.floor(a.eval(x, y, z) + 0.5);
            case "sign" -> (x, y, z) -> Math.signum(a.eval(x, y, z));
            case "mod" -> (x, y, z) -> { double m = b.eval(x, y, z); return ((a.eval(x, y, z) % m) + m) % m; };
            case "atan2" -> (x, y, z) -> Math.atan2(a.eval(x, y, z), b.eval(x, y, z));
            case "pow" -> (x, y, z) -> Math.pow(a.eval(x, y, z), b.eval(x, y, z));
            case "min" -> (x, y, z) -> { double m = Double.POSITIVE_INFINITY; for (Fn f : args) m = Math.min(m, f.eval(x, y, z)); return m; };
            default -> (x, y, z) -> { double m = Double.NEGATIVE_INFINITY; for (Fn f : args) m = Math.max(m, f.eval(x, y, z)); return m; };
        };
    }
}
