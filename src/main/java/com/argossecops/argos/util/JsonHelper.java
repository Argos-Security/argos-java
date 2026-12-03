package com.argossecops.argos.util;

import java.util.*;

/**
 * Minimal, dependency-free JSON utility used by the SDK's wire layer.
 *
 * <p>Supports the JSON subset the Argos API needs: objects, arrays, strings
 * (including all standard escapes and {@code \\uXXXX}), numbers (including
 * negative values and exponents), booleans and {@code null}. It is not a
 * schema validator; malformed input results in an {@link IllegalArgumentException}.</p>
 *
 * <p>The parser is deliberately small because the SDK has a zero-runtime-
 * dependency policy. See {@code docs/limits.md} for the precise limits.</p>
 */
public final class JsonHelper {

    private JsonHelper() {
    }

    public static String toJson(Object obj) {
        if (obj == null) return "null";
        if (obj instanceof String) return quote((String) obj);
        if (obj instanceof Number || obj instanceof Boolean) return obj.toString();
        if (obj instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) obj).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quote(String.valueOf(e.getKey()))).append(':').append(toJson(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (obj instanceof Iterable) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object item : (Iterable<?>) obj) {
                if (!first) sb.append(',');
                first = false;
                sb.append(toJson(item));
            }
            return sb.append(']').toString();
        }
        if (obj.getClass().isArray()) {
            int len = java.lang.reflect.Array.getLength(obj);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < len; i++) {
                if (i > 0) sb.append(',');
                sb.append(toJson(java.lang.reflect.Array.get(obj, i)));
            }
            return sb.append(']').toString();
        }
        return quote(obj.toString());
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    /** Parses any JSON value (object, array, string, number, boolean or null). */
    public static Object parse(String json) {
        if (json == null) throw new IllegalArgumentException("JSON input is null");
        Parser parser = new Parser(json);
        Object value = parser.parseValue();
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw new IllegalArgumentException("Trailing content at position " + parser.position());
        }
        return value;
    }

    /**
     * Parses a JSON object. Returns an empty map for non-object or malformed
     * input, preserving the historical lenient contract used by callers.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseJson(String json) {
        try {
            Object value = parse(json);
            return value instanceof Map ? (Map<String, Object>) value : Collections.emptyMap();
        } catch (RuntimeException e) {
            return Collections.emptyMap();
        }
    }

    private static final class Parser {
        private final String input;
        private int pos;

        private Parser(String input) {
            this.input = input;
        }

        private int position() {
            return pos;
        }

        private boolean atEnd() {
            return pos >= input.length();
        }

        private void skipWhitespace() {
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private Object parseValue() {
            skipWhitespace();
            if (atEnd()) throw error("Unexpected end of input");
            char c = input.charAt(pos);
            switch (c) {
                case '{': return parseObject();
                case '[': return parseArray();
                case '"': return parseString();
                case 't': expectLiteral("true"); return Boolean.TRUE;
                case 'f': expectLiteral("false"); return Boolean.FALSE;
                case 'n': expectLiteral("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
                    throw error("Unexpected character '" + c + "'");
            }
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // {
            skipWhitespace();
            if (peek('}')) { pos++; return map; }
            while (true) {
                skipWhitespace();
                if (!peek('"')) throw error("Expected object key");
                String key = parseString();
                skipWhitespace();
                if (!peek(':')) throw error("Expected ':'");
                pos++;
                map.put(key, parseValue());
                skipWhitespace();
                if (peek(',')) { pos++; continue; }
                if (peek('}')) { pos++; return map; }
                throw error("Expected ',' or '}'");
            }
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++; // [
            skipWhitespace();
            if (peek(']')) { pos++; return list; }
            while (true) {
                list.add(parseValue());
                skipWhitespace();
                if (peek(',')) { pos++; continue; }
                if (peek(']')) { pos++; return list; }
                throw error("Expected ',' or ']'");
            }
        }

        private String parseString() {
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (pos >= input.length()) throw error("Unterminated escape");
                char esc = input.charAt(pos++);
                switch (esc) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> sb.append(parseUnicode());
                    default -> throw error("Invalid escape '\\" + esc + "'");
                }
            }
            throw error("Unterminated string");
        }

        private char parseUnicode() {
            if (pos + 4 > input.length()) throw error("Truncated unicode escape");
            String hex = input.substring(pos, pos + 4);
            pos += 4;
            try {
                return (char) Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                throw error("Invalid unicode escape \\u" + hex);
            }
        }

        private Number parseNumber() {
            int start = pos;
            if (peek('-')) pos++;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            boolean fractional = false;
            if (peek('.')) {
                fractional = true;
                pos++;
                int digits = pos;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
                if (digits == pos) throw error("Expected digits after decimal point");
            }
            if (peek('e') || peek('E')) {
                fractional = true;
                pos++;
                if (peek('+') || peek('-')) pos++;
                int digits = pos;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
                if (digits == pos) throw error("Expected exponent digits");
            }
            String raw = input.substring(start, pos);
            try {
                // Do not use a ternary here: `cond ? double : long` promotes
                // both branches to double and would box every integer as Double.
                if (fractional) return Double.parseDouble(raw);
                return Long.parseLong(raw);
            } catch (NumberFormatException e) {
                throw error("Invalid number '" + raw + "'");
            }
        }

        private void expectLiteral(String literal) {
            if (!input.startsWith(literal, pos)) throw error("Expected '" + literal + "'");
            pos += literal.length();
        }

        private boolean peek(char c) {
            return pos < input.length() && input.charAt(pos) == c;
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at position " + pos);
        }
    }
}
