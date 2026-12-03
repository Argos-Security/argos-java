package com.argossecops.argos.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonHelperEdgeTest {

    @Test
    void roundTripsEscapesAndControlCharacters() {
        String value = "quote \" backslash \\ newline \n tab \t control \u0001";
        String json = JsonHelper.toJson(Map.of("k", value));
        assertTrue(json.contains("\\\""));
        assertTrue(json.contains("\\\\"));
        assertTrue(json.contains("\\n"));
        assertTrue(json.contains("\\t"));
        assertTrue(json.contains("\\u0001"));

        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) JsonHelper.parse(json);
        assertEquals(value, parsed.get("k"));
    }

    @Test
    void parsesUnicodeEscapes() {
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) JsonHelper.parse(
                "{\"emoji\":\"\\ud83d\\ude00\",\"slash\":\"\\/\",\"esc\":\"\\b\\f\\r\"}");
        assertEquals("\uD83D\uDE00", parsed.get("emoji"));
        assertEquals("/", parsed.get("slash"));
        assertEquals("\b\f\r", parsed.get("esc"));
    }

    @Test
    void parsesNegativeAndExponentNumbers() {
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) JsonHelper.parse(
                "{\"neg\":-42,\"exp\":1.5e3,\"small\":-2E-2}");
        assertEquals(-42L, parsed.get("neg"));
        assertEquals(1500.0, parsed.get("exp"));
        assertEquals(-0.02, parsed.get("small"));
    }

    @Test
    void parsesTopLevelArraysAndDeepNesting() {
        Object value = JsonHelper.parse("[{\"a\":[1,{\"b\":true}]},\"x\",null]");
        assertTrue(value instanceof List);
        List<?> list = (List<?>) value;
        assertEquals(3, list.size());
        assertNull(list.get(2));
        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) list.get(0);
        List<?> nested = (List<?>) first.get("a");
        @SuppressWarnings("unchecked")
        Map<String, Object> inner = (Map<String, Object>) nested.get(1);
        assertEquals(true, inner.get("b"));
    }

    @Test
    void parseJsonIsLenientButParseIsStrict() {
        assertEquals(Map.of(), JsonHelper.parseJson("not json"));
        assertEquals(Map.of(), JsonHelper.parseJson("[1,2]"));
        assertThrows(IllegalArgumentException.class, () -> JsonHelper.parse("not json"));
        assertThrows(IllegalArgumentException.class, () -> JsonHelper.parse("{\"a\":1,}"));
        assertThrows(IllegalArgumentException.class, () -> JsonHelper.parse("{\"a\":1} trailing"));
        assertThrows(IllegalArgumentException.class, () -> JsonHelper.parse("\"unterminated"));
        assertThrows(IllegalArgumentException.class, () -> JsonHelper.parse("{\"a\":01x}"));
    }

    @Test
    void serializesArraysAndBooleans() {
        assertEquals("[1,\"two\",true,null]",
                JsonHelper.toJson(new Object[]{1, "two", true, null}));
        assertEquals("null", JsonHelper.toJson(null));
    }
}
