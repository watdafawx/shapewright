package io.github.watdafawx.shapewright.webbridge;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BridgeUtilTest {

    @Test
    void corsHeadersReflectOriginAndAllowPrivateNetwork() {
        Map<String, String> h = BridgeUtil.corsHeaders("https://shapewright.example");
        assertEquals("https://shapewright.example", h.get("Access-Control-Allow-Origin"));
        assertEquals("GET, POST, OPTIONS", h.get("Access-Control-Allow-Methods"));
        assertEquals("Content-Type, X-Shapewright-Token", h.get("Access-Control-Allow-Headers"));
        assertEquals("true", h.get("Access-Control-Allow-Private-Network"));
        assertEquals("600", h.get("Access-Control-Max-Age"));
        assertEquals("Origin", h.get("Vary"));
    }

    @Test
    void corsHeadersWithoutOriginSendNoAllowOrigin() {
        Map<String, String> h = BridgeUtil.corsHeaders(null);
        assertFalse(h.containsKey("Access-Control-Allow-Origin"));
        assertEquals("true", h.get("Access-Control-Allow-Private-Network"));
    }

    @Test
    void sanitizeKeepsSafeCharactersOnly() {
        assertEquals("My House-2.v1", BridgeUtil.sanitizeName("My House-2.v1"));
        assertEquals("b_c", BridgeUtil.sanitizeName("a/b?c")); // only the last path segment is kept
        assertEquals("a_b_c", BridgeUtil.sanitizeName("a:b*c"));
        assertEquals("evil", BridgeUtil.sanitizeName("..\\..\\evil.nbt"));
        assertEquals("tower", BridgeUtil.sanitizeName("tower.NBT"));
        assertEquals("caf_", BridgeUtil.sanitizeName("café"));
    }

    @Test
    void sanitizeRejectsEmptyAndDotNames() {
        assertNull(BridgeUtil.sanitizeName(null));
        assertNull(BridgeUtil.sanitizeName(""));
        assertNull(BridgeUtil.sanitizeName("   "));
        assertNull(BridgeUtil.sanitizeName(".."));
        assertNull(BridgeUtil.sanitizeName("..."));
        assertNull(BridgeUtil.sanitizeName("/"));
    }

    @Test
    void sanitizeStripsLeadingDotsAndTrailingSpacesAndLimitsLength() {
        assertEquals("hidden", BridgeUtil.sanitizeName(".hidden "));
        assertEquals(100, BridgeUtil.sanitizeName("x".repeat(300)).length());
    }

    @Test
    void sanitizeAvoidsWindowsDeviceNames() {
        assertEquals("_CON", BridgeUtil.sanitizeName("CON"));
        assertEquals("_nul.txt", BridgeUtil.sanitizeName("nul.txt"));
        assertEquals("_com1", BridgeUtil.sanitizeName("com1"));
        assertEquals("console", BridgeUtil.sanitizeName("console"));
    }

    @Test
    void tokenCheckIsExactAndRejectsMissing() {
        assertTrue(BridgeUtil.tokenMatches("abc123", "abc123"));
        assertFalse(BridgeUtil.tokenMatches("abc123", "abc124"));
        assertFalse(BridgeUtil.tokenMatches("abc123", "abc1234"));
        assertFalse(BridgeUtil.tokenMatches("abc123", null));
        assertFalse(BridgeUtil.tokenMatches("abc123", ""));
        assertFalse(BridgeUtil.tokenMatches("", ""));
        assertFalse(BridgeUtil.tokenMatches(null, "x"));
    }

    @Test
    void generatedTokenHas24SafeCharsAndDiffers() {
        String a = BridgeUtil.generateToken(new Random(1));
        String b = BridgeUtil.generateToken(new Random(2));
        assertEquals(24, a.length());
        assertTrue(a.matches("[A-Za-z0-9]{24}"));
        assertNotEquals(a, b);
        assertEquals(24, BridgeUtil.generateToken().length());
    }

    @Test
    void lanKeywordAllowsLocalNetworkPages() {
        List<String> lan = List.of("lan");
        assertTrue(BridgeUtil.originAllowedForPost("http://192.168.50.3:8480", lan));
        assertTrue(BridgeUtil.originAllowedForPost("http://10.0.0.7", lan));
        assertTrue(BridgeUtil.originAllowedForPost("http://172.16.4.1:80", lan));
        assertTrue(BridgeUtil.originAllowedForPost("http://172.31.255.255", lan));
        assertTrue(BridgeUtil.originAllowedForPost("http://169.254.1.1", lan));
        assertTrue(BridgeUtil.originAllowedForPost("http://rig:8480", lan));
        assertTrue(BridgeUtil.originAllowedForPost("http://rig.local:8480", lan));
        assertTrue(BridgeUtil.originAllowedForPost("https://nas.home.arpa", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://172.32.0.1", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://172.15.0.1", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://8.8.8.8", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://192.169.1.1", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://192.168.1.1.evil.example", lan));
        assertFalse(BridgeUtil.originAllowedForPost("https://evil.example", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://999.168.1.1", lan));
        assertFalse(BridgeUtil.originAllowedForPost("http://192.168.1.1@evil.example", lan));
        // without the keyword, LAN pages are not allowed
        assertFalse(BridgeUtil.originAllowedForPost("http://192.168.50.3:8480", List.of()));
        assertTrue(BridgeUtil.originAllowedForPost("http://192.168.50.3:8480", List.of("LAN ")));
    }

    @Test
    void postOriginRules() {
        List<String> configured = List.of("https://web.example.com/", "HTTP://Other.Example:8080");
        assertTrue(BridgeUtil.originAllowedForPost(null, configured));
        assertTrue(BridgeUtil.originAllowedForPost("", configured));
        assertTrue(BridgeUtil.originAllowedForPost("http://localhost:5173", configured));
        assertTrue(BridgeUtil.originAllowedForPost("http://127.0.0.1:8080", configured));
        assertTrue(BridgeUtil.originAllowedForPost("https://localhost", configured));
        assertTrue(BridgeUtil.originAllowedForPost("http://[::1]:3000", configured));
        assertTrue(BridgeUtil.originAllowedForPost("https://web.example.com", configured));
        assertTrue(BridgeUtil.originAllowedForPost("http://other.example:8080", configured));
        assertFalse(BridgeUtil.originAllowedForPost("https://evil.example", configured));
        assertFalse(BridgeUtil.originAllowedForPost("http://localhost.evil.example", configured));
        assertFalse(BridgeUtil.originAllowedForPost("http://127.0.0.1.evil.example", configured));
        assertFalse(BridgeUtil.originAllowedForPost("null", configured));
        assertFalse(BridgeUtil.originAllowedForPost("https://web.example.com.evil.io", configured));
        assertFalse(BridgeUtil.originAllowedForPost("https://web.example.com", List.of()));
    }

    @Test
    void hostHeaderMustBeLoopback() {
        assertTrue(BridgeUtil.hostAllowed("127.0.0.1:47863"));
        assertTrue(BridgeUtil.hostAllowed("localhost:47863"));
        assertTrue(BridgeUtil.hostAllowed("LOCALHOST"));
        assertTrue(BridgeUtil.hostAllowed("[::1]:47863"));
        assertTrue(BridgeUtil.hostAllowed(null));
        assertFalse(BridgeUtil.hostAllowed("evil.example:47863"));
        assertFalse(BridgeUtil.hostAllowed("127.0.0.1.evil.example"));
        assertFalse(BridgeUtil.hostAllowed("192.168.1.5:47863"));
    }

    @Test
    void queryParsing() {
        Map<String, String> q = BridgeUtil.parseQuery("name=My%20House&overwrite=1&all");
        assertEquals("My House", q.get("name"));
        assertTrue(BridgeUtil.flag(q, "overwrite"));
        assertTrue(BridgeUtil.flag(q, "all"));
        assertFalse(BridgeUtil.flag(q, "missing"));
        assertFalse(BridgeUtil.flag(BridgeUtil.parseQuery("all=0"), "all"));
        assertTrue(BridgeUtil.flag(BridgeUtil.parseQuery("all=true"), "all"));
        assertTrue(BridgeUtil.parseQuery(null).isEmpty());
    }
}
