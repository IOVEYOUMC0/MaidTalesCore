package io.github.tlm.converter.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Deterministic block YAML for Gson configuration trees, without aliases or comments. */
public final class CeYamlWriter {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Pattern PLAIN = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_./:@=+\\-]*");
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
    private static final Set<String> RESERVED = Set.of("null", "true", "false", "yes", "no", "on", "off", "y", "n");

    private CeYamlWriter() { }

    public static String toYaml(JsonElement root) {
        StringBuilder out = new StringBuilder();
        appendNode(out, root, 0);
        return out.toString();
    }

    private static void appendNode(StringBuilder out, JsonElement value, int indent) {
        if (value != null && value.isJsonObject() && !value.getAsJsonObject().isEmpty()) {
            for (Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet()) {
                indent(out, indent);
                out.append(string(entry.getKey())).append(':');
                appendValue(out, entry.getValue(), indent);
            }
        } else if (value != null && value.isJsonArray() && !value.getAsJsonArray().isEmpty()) {
            for (JsonElement entry : value.getAsJsonArray()) {
                indent(out, indent);
                out.append('-');
                appendValue(out, entry, indent);
            }
        } else {
            indent(out, indent);
            appendScalar(out, value, indent);
        }
    }

    private static void appendValue(StringBuilder out, JsonElement value, int indent) {
        if (value != null && ((value.isJsonObject() && !value.getAsJsonObject().isEmpty())
                || (value.isJsonArray() && !value.getAsJsonArray().isEmpty()))) {
            out.append('\n');
            appendNode(out, value, indent + 2);
        } else {
            out.append(' ');
            appendScalar(out, value, indent);
        }
    }

    private static void appendScalar(StringBuilder out, JsonElement value, int indent) {
        if (value == null || value.isJsonNull()) {
            out.append("null\n");
        } else if (value.isJsonObject()) {
            out.append("{}\n");
        } else if (value.isJsonArray()) {
            out.append("[]\n");
        } else {
            JsonPrimitive primitive = value.getAsJsonPrimitive();
            if (primitive.isString()) {
                String text = primitive.getAsString();
                if (literal(text)) {
                    // Explicit indentation preserves leading spaces; keep/strip preserves every final LF.
                    out.append(text.endsWith("\n") ? "|2+\n" : "|2-\n");
                    String[] lines = text.split("\n", -1);
                    int count = text.endsWith("\n") ? lines.length - 1 : lines.length;
                    for (int i = 0; i < count; i++) {
                        indent(out, indent + 2);
                        out.append(lines[i]).append('\n');
                    }
                } else {
                    out.append(string(text)).append('\n');
                }
            } else if (primitive.isBoolean()) {
                out.append(primitive.getAsBoolean()).append('\n');
            } else {
                String number = primitive.getAsString();
                if (!NUMBER.matcher(number).matches()) {
                    throw new IllegalArgumentException("Not a finite JSON number: " + number);
                }
                // A decimal mantissa and signed exponent also resolve as numbers in YAML 1.1 readers.
                int exponent = Math.max(number.indexOf('e'), number.indexOf('E'));
                if (exponent >= 0) {
                    String mantissa = number.substring(0, exponent);
                    String power = number.substring(exponent + 1);
                    number = mantissa + (mantissa.indexOf('.') < 0 ? ".0" : "") + "e"
                            + (power.startsWith("+") || power.startsWith("-") ? "" : "+") + power;
                }
                out.append(number).append('\n');
            }
        }
    }

    private static boolean literal(String text) {
        if (text.indexOf('\n') < 0) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c < 0x20 && c != '\n' && c != '\t') || c == 0x85 || c == 0x2028 || c == 0x2029
                    || (c >= 0x7f && c <= 0x9f) || c == 0xfffe || c == 0xffff) return false;
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(++i))) return false;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static String string(String text) {
        if (PLAIN.matcher(text).matches() && !text.endsWith(":")
                && !RESERVED.contains(text.toLowerCase(Locale.ROOT))) return text;
        String quoted = JSON.toJson(text);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < quoted.length(); i++) {
            char c = quoted.charAt(i);
            if ((c >= 0x7f && c <= 0x9f) || c == 0xfffe || c == 0xffff
                    || (Character.isSurrogate(c) && !(Character.isHighSurrogate(c)
                    && i + 1 < quoted.length() && Character.isLowSurrogate(quoted.charAt(i + 1))))) {
                out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            } else {
                out.append(c);
                if (Character.isHighSurrogate(c)) out.append(quoted.charAt(++i));
            }
        }
        return out.toString();
    }

    private static void indent(StringBuilder out, int indent) {
        out.append(" ".repeat(indent));
    }
}
