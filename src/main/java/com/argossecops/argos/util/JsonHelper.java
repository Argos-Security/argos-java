package com.argossecops.argos.util;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Minimal zero-dependency JSON utility.
 * Note: This is a simplified implementation for the SDK's internal needs.
 */
public class JsonHelper {

    public static String toJson(Object obj) {
        if (obj == null) return "null";
        if (obj instanceof String) return "\"" + escape((String) obj) + "\"";
        if (obj instanceof Number || obj instanceof Boolean) return obj.toString();
        if (obj instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) obj;
            return "{" + map.entrySet().stream()
                    .map(e -> "\"" + escape(e.getKey().toString()) + "\":" + toJson(e.getValue()))
                    .collect(Collectors.joining(",")) + "}";
        }
        if (obj instanceof Iterable) {
            List<String> parts = new ArrayList<>();
            for (Object item : (Iterable<?>) obj) {
                parts.add(toJson(item));
            }
            return "[" + String.join(",", parts) + "]";
        }
        if (obj instanceof Object[]) {
            return toJson(Arrays.asList((Object[]) obj));
        }
        return "\"" + escape(obj.toString()) + "\"";
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\b", "\\b")
                .replace("\f", "\\f")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    /**
     * Extremely basic JSON parser for API responses.
     * In a production environment, users might prefer a real JSON library,
     * but this keeps the SDK dependency-free.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseJson(String json) {
        json = json.trim();
        if (json.startsWith("{")) {
            return (Map<String, Object>) parseValue(json);
        }
        return Collections.emptyMap();
    }

    private static Object parseValue(String json) {
        json = json.trim();
        if (json.startsWith("{")) {
            Map<String, Object> map = new LinkedHashMap<>();
            String inner = json.substring(1, json.length() - 1).trim();
            if (inner.isEmpty()) return map;
            
            // Simple split by comma, respecting nested structures (approximate)
            List<String> pairs = splitTopLevel(inner, ',');
            for (String pair : pairs) {
                int colonIdx = pair.indexOf(':');
                if (colonIdx > 0) {
                    String key = stripQuotes(pair.substring(0, colonIdx).trim());
                    Object value = parseValue(pair.substring(colonIdx + 1).trim());
                    map.put(key, value);
                }
            }
            return map;
        } else if (json.startsWith("[")) {
            List<Object> list = new ArrayList<>();
            String inner = json.substring(1, json.length() - 1).trim();
            if (inner.isEmpty()) return list;
            
            List<String> items = splitTopLevel(inner, ',');
            for (String item : items) {
                list.add(parseValue(item.trim()));
            }
            return list;
        } else if (json.startsWith("\"")) {
            return stripQuotes(json);
        } else if ("true".equals(json)) {
            return true;
        } else if ("false".equals(json)) {
            return false;
        } else if ("null".equals(json)) {
            return null;
        } else {
            try {
                if (json.contains(".")) return Double.parseDouble(json);
                return Long.parseLong(json);
            } catch (NumberFormatException e) {
                return json;
            }
        }
    }

    private static List<String> splitTopLevel(String s, char delimiter) {
        List<String> result = new ArrayList<>();
        int braceCount = 0;
        int bracketCount = 0;
        boolean inQuotes = false;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\"' && (i == 0 || s.charAt(i-1) != '\\')) inQuotes = !inQuotes;
            if (!inQuotes) {
                if (c == '{') braceCount++;
                else if (c == '}') braceCount--;
                else if (c == '[') bracketCount++;
                else if (c == ']') bracketCount--;
                else if (c == delimiter && braceCount == 0 && bracketCount == 0) {
                    result.add(s.substring(start, i));
                    start = i + 1;
                }
            }
        }
        result.add(s.substring(start));
        return result;
    }

    private static String stripQuotes(String s) {
        if (s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1)
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\");
        }
        return s;
    }
}
