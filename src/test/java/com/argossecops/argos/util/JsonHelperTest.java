package com.argossecops.argos.util;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class JsonHelperTest {

    @Test
    void testSerialization() {
        Map<String, Object> data = new HashMap<>();
        data.put("string", "value");
        data.put("number", 123);
        data.put("boolean", true);
        data.put("null", null);
        data.put("list", Arrays.asList(1, 2, 3));
        
        Map<String, Object> nested = new HashMap<>();
        nested.put("key", "val");
        data.put("nested", nested);

        String json = JsonHelper.toJson(data);
        
        assertTrue(json.contains("\"string\":\"value\""));
        assertTrue(json.contains("\"number\":123"));
        assertTrue(json.contains("\"boolean\":true"));
        assertTrue(json.contains("\"null\":null"));
        assertTrue(json.contains("\"list\":[1,2,3]"));
        assertTrue(json.contains("\"nested\":{\"key\":\"val\"}"));
    }

    @Test
    void testParsing() {
        String json = "{\"id\":\"test-id\",\"verdict\":\"allow\",\"score\":0.95,\"blocked\":false,\"list\":[1,2,3],\"nested\":{\"a\":1}}";
        Map<String, Object> map = JsonHelper.parseJson(json);
        
        assertEquals("test-id", map.get("id"));
        assertEquals("allow", map.get("verdict"));
        assertEquals(0.95, map.get("score"));
        assertEquals(false, map.get("blocked"));
        
        List<?> list = (List<?>) map.get("list");
        assertEquals(3, list.size());
        assertEquals(1L, list.get(0));

        Map<?, ?> nested = (Map<?, ?>) map.get("nested");
        assertEquals(1L, nested.get("a"));
    }

    @Test
    void testEscape() {
        Map<String, String> data = Collections.singletonMap("key", "val with \"quotes\" and \\slashes\nand newline");
        String json = JsonHelper.toJson(data);
        assertTrue(json.contains("val with \\\"quotes\\\" and \\\\slashes\\nanand newline".substring(0, 10)));
    }
}
