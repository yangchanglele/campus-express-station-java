package station;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * 零依赖 RFC-8259 JSON 编解码与参数解析模块（从 WebServer.java 拆分，保持 Web 端纯 JDK 17 零第三方依赖）。
 */
final class WebJson {
    private WebJson() {}

    static Object parse(String raw) {
        return new MiniJsonParser(raw).parseValue();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parseObject(String raw) {
        String s = raw == null ? "" : raw.strip();
        if (s.isEmpty()) return Map.of();
        Object parsed = parse(s);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("请求数据必须是 JSON 对象");
        }
        return (Map<String, Object>) map;
    }

    static String errorJson(String message) {
        return "{\"error\":" + q(message) + "}";
    }

    static String yuanPlain(int cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static String shortSha(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return Long.toHexString(data.length);
        }
    }

    static Map<String, String> parseFormUrlEncoded(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            out.put(URLDecoder.decode(k, StandardCharsets.UTF_8),
                    URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return out;
    }

    static byte[] decodeBase64Photo(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String clean = raw.strip();
        int comma = clean.indexOf(',');
        if (clean.startsWith("data:") && comma >= 0) {
            clean = clean.substring(comma + 1).strip();
        }
        if (clean.isEmpty()) return null;
        try {
            return Base64.getDecoder().decode(clean);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("照片数据编码格式无效，请重新选择图片");
        }
    }

    static String queryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) return "";
        String prefix = key + "=";
        for (String pair : rawQuery.split("&")) {
            if (pair.startsWith(prefix)) {
                return pair.substring(prefix.length());
            }
        }
        return "";
    }

    static long parseLongSafe(String raw) {
        if (raw == null || raw.isBlank()) return 0L;
        try { return Long.parseLong(raw.strip()); } catch (NumberFormatException e) { return 0L; }
    }

    static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    static int intVal(Object v, String field) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.strip()); } catch (NumberFormatException ignored) {}
        }
        throw new IllegalArgumentException(field + "格式不正确");
    }

    static long longVal(Object v, String field) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.strip()); } catch (NumberFormatException ignored) {}
        }
        throw new IllegalArgumentException(field + "格式不正确");
    }

    static List<Long> longListVal(Object v, String field) {
        if (!(v instanceof List<?> list)) throw new IllegalArgumentException(field + "须为数组格式");
        List<Long> out = new ArrayList<>(list.size());
        for (Object item : list) out.add(longVal(item, field));
        return out;
    }

    static boolean boolVal(Object v, boolean fallback) {
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    static String qNullable(String value) {
        return value == null ? "null" : q(value);
    }

    static String q(String value) {
        if (value == null) return "\"\"";
        StringBuilder sb = new StringBuilder(value.length() + 4);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** 极简 RFC-8259 JSON 解析器。 */
    private static final class MiniJsonParser {
        private final String s;
        private int i;

        MiniJsonParser(String s) { this.s = s; }

        Object parseValue() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("JSON 内容不完整");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> expect("true", Boolean.TRUE);
                case 'f' -> expect("false", Boolean.FALSE);
                case 'n' -> expect("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield parseNumber();
                    throw new IllegalArgumentException("JSON 语法错误");
                }
            };
        }

        private Map<String, Object> parseObject() {
            i++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek('}')) { i++; return map; }
            while (true) {
                skipWs();
                if (!peek('"')) throw new IllegalArgumentException("JSON 键必须为字符串");
                String key = parseString();
                skipWs();
                if (!peek(':')) throw new IllegalArgumentException("JSON 缺少冒号");
                i++;
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (peek(',')) { i++; continue; }
                if (peek('}')) { i++; return map; }
                throw new IllegalArgumentException("JSON 对象未正确闭合");
            }
        }

        private List<Object> parseArray() {
            i++;
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek(']')) { i++; return list; }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (peek(',')) { i++; continue; }
                if (peek(']')) { i++; return list; }
                throw new IllegalArgumentException("JSON 数组未正确闭合");
            }
        }

        private String parseString() {
            i++;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw new IllegalArgumentException("JSON 转义不完整");
                    char esc = s.charAt(i++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw new IllegalArgumentException("JSON Unicode 转义无效");
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw new IllegalArgumentException("未知的 JSON 转义字符");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("JSON 字符串未闭合");
        }

        private Number parseNumber() {
            int start = i;
            if (peek('-')) i++;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            boolean floating = false;
            if (peek('.')) {
                floating = true;
                i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (peek('e') || peek('E')) {
                floating = true;
                i++;
                if (peek('+') || peek('-')) i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            String token = s.substring(start, i);
            try {
                return floating ? Double.parseDouble(token) : Long.parseLong(token);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("JSON 数值格式错误");
            }
        }

        private Object expect(String lit, Object val) {
            if (s.startsWith(lit, i)) { i += lit.length(); return val; }
            throw new IllegalArgumentException("JSON 字面量错误");
        }

        private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }

        private void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }
    }
}
