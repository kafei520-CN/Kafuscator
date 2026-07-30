package dev.mckafei.obf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class MixinRefmapRemapper {
    private MixinRefmapRemapper() {
    }

    static byte[] remap(byte[] bytes, PlanRemapper remapper) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        try {
            Parser parser = new Parser(text);
            JsonValue root = parser.parseValue();
            parser.skipWhitespace();
            if (!parser.isAtEnd() || !(root instanceof JsonObject rootObject)) {
                return bytes;
            }

            boolean changed = remapRoot(rootObject, remapper);
            if (!changed) {
                return bytes;
            }

            return Writer.write(root).getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException ex) {
            return bytes;
        }
    }

    private static boolean remapRoot(JsonObject root, PlanRemapper remapper) {
        boolean changed = false;
        changed |= remapMappings(root, remapper);
        changed |= remapData(root, remapper);
        return changed;
    }

    private static boolean remapMappings(JsonObject root, PlanRemapper remapper) {
        JsonValue value = root.get("mappings");
        if (!(value instanceof JsonObject mappings)) {
            return false;
        }
        return remapClassKeys(mappings, remapper);
    }

    private static boolean remapData(JsonObject root, PlanRemapper remapper) {
        JsonValue value = root.get("data");
        if (!(value instanceof JsonObject contexts)) {
            return false;
        }

        boolean changed = false;
        for (JsonEntry context : contexts.entries) {
            if (context.value() instanceof JsonObject classMap) {
                changed |= remapClassKeys(classMap, remapper);
            }
        }
        return changed;
    }

    private static boolean remapClassKeys(JsonObject object, PlanRemapper remapper) {
        boolean changed = false;
        for (JsonEntry entry : object.entries) {
            String mapped = remapper.mapMixinClassString(entry.key());
            if (!mapped.equals(entry.key())) {
                entry.key = mapped;
                changed = true;
            }
        }
        return changed;
    }

    private sealed interface JsonValue permits JsonObject, JsonArray, JsonString, JsonLiteral {
    }

    private static final class JsonObject implements JsonValue {
        private final List<JsonEntry> entries = new ArrayList<>();

        JsonValue get(String key) {
            for (JsonEntry entry : entries) {
                if (entry.key().equals(key)) {
                    return entry.value();
                }
            }
            return null;
        }
    }

    private static final class JsonEntry {
        private String key;
        private final JsonValue value;

        JsonEntry(String key, JsonValue value) {
            this.key = key;
            this.value = value;
        }

        String key() {
            return key;
        }

        JsonValue value() {
            return value;
        }
    }

    private static final class JsonArray implements JsonValue {
        private final List<JsonValue> values = new ArrayList<>();
    }

    private record JsonString(String value) implements JsonValue {
    }

    private record JsonLiteral(String raw) implements JsonValue {
    }

    private static final class Parser {
        private final String text;
        private int index;

        Parser(String text) {
            this.text = text;
        }

        JsonValue parseValue() {
            skipWhitespace();
            if (isAtEnd()) {
                throw error("Unexpected end of JSON");
            }

            char c = text.charAt(index);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> new JsonString(parseString());
                default -> parseLiteral();
            };
        }

        private JsonObject parseObject() {
            expect('{');
            JsonObject object = new JsonObject();
            skipWhitespace();
            if (consume('}')) {
                return object;
            }

            while (true) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                JsonValue value = parseValue();
                object.entries.add(new JsonEntry(key, value));
                skipWhitespace();
                if (consume('}')) {
                    return object;
                }
                expect(',');
            }
        }

        private JsonArray parseArray() {
            expect('[');
            JsonArray array = new JsonArray();
            skipWhitespace();
            if (consume(']')) {
                return array;
            }

            while (true) {
                array.values.add(parseValue());
                skipWhitespace();
                if (consume(']')) {
                    return array;
                }
                expect(',');
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (!isAtEnd()) {
                char c = text.charAt(index++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }

                if (isAtEnd()) {
                    throw error("Unterminated escape sequence");
                }
                char escaped = text.charAt(index++);
                switch (escaped) {
                    case '"', '\\', '/' -> out.append(escaped);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> out.append(parseUnicodeEscape());
                    default -> throw error("Invalid escape sequence");
                }
            }
            throw error("Unterminated string");
        }

        private char parseUnicodeEscape() {
            if (index + 4 > text.length()) {
                throw error("Incomplete unicode escape");
            }
            int value = 0;
            for (int i = 0; i < 4; i++) {
                char digit = text.charAt(index++);
                int hex = Character.digit(digit, 16);
                if (hex < 0) {
                    throw error("Invalid unicode escape");
                }
                value = (value << 4) | hex;
            }
            return (char) value;
        }

        private JsonLiteral parseLiteral() {
            int start = index;
            while (!isAtEnd()) {
                char c = text.charAt(index);
                if (c == ',' || c == ']' || c == '}' || Character.isWhitespace(c)) {
                    break;
                }
                index++;
            }
            if (start == index) {
                throw error("Unexpected character");
            }
            return new JsonLiteral(text.substring(start, index));
        }

        private void skipWhitespace() {
            while (!isAtEnd() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }

        private boolean consume(char expected) {
            if (!isAtEnd() && text.charAt(index) == expected) {
                index++;
                return true;
            }
            return false;
        }

        private void expect(char expected) {
            if (!consume(expected)) {
                throw error("Expected '" + expected + "'");
            }
        }

        private boolean isAtEnd() {
            return index >= text.length();
        }

        private IllegalStateException error(String message) {
            return new IllegalStateException(message + " at position " + index);
        }
    }

    private static final class Writer {
        private Writer() {
        }

        static String write(JsonValue value) {
            StringBuilder out = new StringBuilder();
            write(value, out, 0);
            return out.toString();
        }

        private static void write(JsonValue value, StringBuilder out, int indent) {
            if (value instanceof JsonObject object) {
                writeObject(object, out, indent);
                return;
            }
            if (value instanceof JsonArray array) {
                writeArray(array, out, indent);
                return;
            }
            if (value instanceof JsonString string) {
                out.append('"').append(escape(string.value())).append('"');
                return;
            }
            if (value instanceof JsonLiteral literal) {
                out.append(literal.raw());
                return;
            }
            throw new IllegalStateException("Unknown JSON value type: " + value.getClass().getName());
        }

        private static void writeObject(JsonObject object, StringBuilder out, int indent) {
            if (object.entries.isEmpty()) {
                out.append("{}");
                return;
            }

            out.append('{').append('\n');
            for (int i = 0; i < object.entries.size(); i++) {
                JsonEntry entry = object.entries.get(i);
                indent(out, indent + 2);
                out.append('"').append(escape(entry.key())).append("\": ");
                write(entry.value(), out, indent + 2);
                if (i + 1 < object.entries.size()) {
                    out.append(',');
                }
                out.append('\n');
            }
            indent(out, indent);
            out.append('}');
        }

        private static void writeArray(JsonArray array, StringBuilder out, int indent) {
            if (array.values.isEmpty()) {
                out.append("[]");
                return;
            }

            out.append('[').append('\n');
            for (int i = 0; i < array.values.size(); i++) {
                indent(out, indent + 2);
                write(array.values.get(i), out, indent + 2);
                if (i + 1 < array.values.size()) {
                    out.append(',');
                }
                out.append('\n');
            }
            indent(out, indent);
            out.append(']');
        }

        private static void indent(StringBuilder out, int indent) {
            for (int i = 0; i < indent; i++) {
                out.append(' ');
            }
        }

        private static String escape(String value) {
            StringBuilder out = new StringBuilder(value.length());
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            return out.toString();
        }
    }
}
