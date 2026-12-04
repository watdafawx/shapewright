package io.github.watdafawx.shapewright.webbridge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/** Pure helpers for the web bridge (no Minecraft classes, so they are unit tested). */
public final class BridgeUtil {

    private BridgeUtil() {}

    private static final String TOKEN_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    public static final int TOKEN_LENGTH = 24;

    /** A random token of {@link #TOKEN_LENGTH} characters (no look-alike characters). */
    public static String generateToken(Random random) {
        StringBuilder sb = new StringBuilder(TOKEN_LENGTH);
        for (int i = 0; i < TOKEN_LENGTH; i++) sb.append(TOKEN_CHARS.charAt(random.nextInt(TOKEN_CHARS.length())));
        return sb.toString();
    }

    public static String generateToken() {
        return generateToken(new SecureRandom());
    }

    /** Constant-time token comparison; false when either side is missing or empty. */
    public static boolean tokenMatches(String expected, String given) {
        if (expected == null || expected.isEmpty() || given == null || given.isEmpty()) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The CORS headers every response carries. {@code origin} is the request's Origin header (may be
     * null: then no Allow-Origin is sent, only the static ones).
     */
    public static Map<String, String> corsHeaders(String origin) {
        Map<String, String> h = new LinkedHashMap<>();
        if (origin != null && !origin.isEmpty()) h.put("Access-Control-Allow-Origin", origin);
        h.put("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        h.put("Access-Control-Allow-Headers", "Content-Type, X-Shapewright-Token");
        h.put("Access-Control-Allow-Private-Network", "true");
        h.put("Access-Control-Max-Age", "600");
        h.put("Access-Control-Expose-Headers", "X-Atlas-Tile, X-Atlas-Cols");
        h.put("Vary", "Origin");
        return h;
    }

    /** Lower-cases and strips a trailing slash, so config entries compare against Origin headers. */
    static String normalizeOrigin(String origin) {
        String o = origin.trim().toLowerCase(Locale.ROOT);
        while (o.endsWith("/")) o = o.substring(0, o.length() - 1);
        return o;
    }

    /**
     * Whether a browser page at {@code origin} may POST: no Origin at all (curl, scripts), a
     * localhost / 127.0.0.1 page, or an origin the user listed in the config.
     */
    public static boolean originAllowedForPost(String origin, Collection<String> configured) {
        if (origin == null || origin.isEmpty()) return true;
        String o = normalizeOrigin(origin);
        if (isLocalOrigin(o)) return true;
        if (configured != null) {
            for (String c : configured) if (c != null && !c.isBlank() && normalizeOrigin(c).equals(o)) return true;
        }
        return false;
    }

    private static boolean isLocalOrigin(String o) {
        String rest;
        if (o.startsWith("http://")) rest = o.substring(7);
        else if (o.startsWith("https://")) rest = o.substring(8);
        else return false;
        return isLocalHost(rest);
    }

    /** {@code host[:port]} where host is localhost or 127.0.0.1 (also [::1]). */
    private static boolean isLocalHost(String hostPort) {
        String host = hostPort;
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            if (end < 0) return false;
            String v6 = host.substring(0, end + 1);
            String port = host.substring(end + 1);
            return v6.equals("[::1]") && validPortSuffix(port);
        }
        int colon = host.indexOf(':');
        String port = "";
        if (colon >= 0) {
            port = host.substring(colon);
            host = host.substring(0, colon);
        }
        return (host.equals("localhost") || host.equals("127.0.0.1")) && validPortSuffix(port);
    }

    private static boolean validPortSuffix(String suffix) {
        if (suffix.isEmpty()) return true;
        if (suffix.length() < 2 || suffix.charAt(0) != ':') return false;
        for (int i = 1; i < suffix.length(); i++) if (!Character.isDigit(suffix.charAt(i))) return false;
        return true;
    }

    /** The Host header must be loopback: stops DNS-rebinding pages from reading the bridge. */
    public static boolean hostAllowed(String hostHeader) {
        if (hostHeader == null || hostHeader.isEmpty()) return true; // HTTP/1.0 clients
        return isLocalHost(hostHeader.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * A safe file base name from user input: only {@code [A-Za-z0-9._ -]}, no ".nbt" suffix, no
     * leading/trailing dots or spaces, no Windows device names, at most 100 chars. Null when nothing
     * usable is left.
     */
    public static String sanitizeName(String raw) {
        if (raw == null) return null;
        String s = raw.strip();
        // keep only the last path segment, however it was written
        int cut = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (cut >= 0) s = s.substring(cut + 1);
        if (s.toLowerCase(Locale.ROOT).endsWith(".nbt")) s = s.substring(0, s.length() - 4);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == ' ' || c == '-';
            sb.append(ok ? c : '_');
        }
        s = sb.toString();
        int start = 0, end = s.length();
        while (start < end && (s.charAt(start) == '.' || s.charAt(start) == ' ')) start++;
        while (end > start && (s.charAt(end - 1) == '.' || s.charAt(end - 1) == ' ')) end--;
        s = s.substring(start, end);
        if (s.length() > 100) s = s.substring(0, 100).stripTrailing();
        if (s.isEmpty()) return null;
        String stem = s.indexOf('.') >= 0 ? s.substring(0, s.indexOf('.')) : s;
        stem = stem.strip().toUpperCase(Locale.ROOT);
        if (stem.matches("CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]")) s = "_" + s;
        return s;
    }

    /** Decoded query parameters ({@code a=1&b}); later duplicates win. */
    public static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return out;
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            out.put(decode(k), decode(v));
        }
        return out;
    }

    private static String decode(String s) {
        try {
            return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    /** {@code all=1}, {@code all=true} or a bare {@code all}. */
    public static boolean flag(Map<String, String> query, String key) {
        String v = query.get(key);
        if (v == null) return false;
        v = v.trim().toLowerCase(Locale.ROOT);
        return v.isEmpty() || v.equals("1") || v.equals("true") || v.equals("yes");
    }
}
