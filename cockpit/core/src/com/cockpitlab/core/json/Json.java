package com.cockpitlab.core.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 自带的小型 JSON 读写。车机、手机、电脑共用，不依赖任何第三方库。 */
public final class Json {
    private static final int MAX_DEPTH = 40;

    private Json() { }

    public static final class ParseError extends RuntimeException {
        public ParseError(String m) { super(m); }
    }

    // ---------------------------------------------------------------- 读

    public static Object parse(String s) {
        P p = new P(s);
        p.ws();
        Object v = p.value(0);
        p.ws();
        if (p.i != s.length()) throw new ParseError("第 " + p.i + " 个字符后有多余内容");
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObj(String s) {
        Object v = parse(s);
        if (!(v instanceof Map)) throw new ParseError("最外层应为对象");
        return (Map<String, Object>) v;
    }

    private static final class P {
        final String s;
        int i;

        P(String s) { this.s = s; }

        void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\uFEFF') i++;
                else break;
            }
        }

        ParseError err(String m) { return new ParseError("第 " + i + " 个字符：" + m); }

        Object value(int depth) {
            if (depth > MAX_DEPTH) throw err("嵌套太深");
            if (i >= s.length()) throw err("内容提前结束");
            char c = s.charAt(i);
            if (c == '{') return obj(depth);
            if (c == '[') return arr(depth);
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            return num();
        }

        Map<String, Object> obj(int depth) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            i++;
            ws();
            if (peek('}')) return m;
            while (true) {
                ws();
                if (i >= s.length() || s.charAt(i) != '"') throw err("应为带引号的键名");
                String k = str();
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw err("缺少冒号");
                i++;
                ws();
                m.put(k, value(depth + 1));
                ws();
                if (peek('}')) return m;
                if (i >= s.length() || s.charAt(i) != ',') throw err("缺少逗号或右花括号");
                i++;
            }
        }

        List<Object> arr(int depth) {
            List<Object> a = new ArrayList<Object>();
            i++;
            ws();
            if (peek(']')) return a;
            while (true) {
                ws();
                a.add(value(depth + 1));
                ws();
                if (peek(']')) return a;
                if (i >= s.length() || s.charAt(i) != ',') throw err("缺少逗号或右方括号");
                i++;
            }
        }

        boolean peek(char c) {
            if (i < s.length() && s.charAt(i) == c) { i++; return true; }
            return false;
        }

        String str() {
            StringBuilder b = new StringBuilder();
            i++;
            while (true) {
                if (i >= s.length()) throw err("字符串没有结束");
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c < 0x20) throw err("字符串里有控制字符");
                if (c != '\\') { b.append(c); continue; }
                if (i >= s.length()) throw err("转义没有结束");
                char e = s.charAt(i++);
                switch (e) {
                    case '"': case '\\': case '/': b.append(e); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw err("\\u 不完整");
                        try { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); }
                        catch (NumberFormatException x) { throw err("\\u 不是十六进制"); }
                        i += 4;
                        break;
                    default: throw err("不认识的转义 \\" + e);
                }
            }
        }

        Object num() {
            int b = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String t = s.substring(b, i);
            if (t.isEmpty()) throw err("不认识的内容");
            try {
                if (t.indexOf('.') < 0 && t.indexOf('e') < 0 && t.indexOf('E') < 0) return Long.valueOf(t);
                double d = Double.parseDouble(t);
                if (Double.isInfinite(d) || Double.isNaN(d)) throw err("数字超出范围");
                return d;
            } catch (NumberFormatException x) { throw err("数字写法不对：" + t); }
        }
    }

    // ---------------------------------------------------------------- 写

    public static String write(Object v) {
        StringBuilder b = new StringBuilder();
        put(b, v, -1, 0);
        return b.toString();
    }

    public static String pretty(Object v) {
        StringBuilder b = new StringBuilder();
        put(b, v, 2, 0);
        return b.append('\n').toString();
    }

    private static void nl(StringBuilder b, int ind, int lv) {
        if (ind < 0) return;
        b.append('\n');
        for (int k = 0; k < ind * lv; k++) b.append(' ');
    }

    private static void put(StringBuilder b, Object v, int ind, int lv) {
        if (v == null) { b.append("null"); return; }
        if (v instanceof Boolean) { b.append(v); return; }
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) { b.append("null"); return; }
            if (v instanceof Double || v instanceof Float) {
                if (d == Math.rint(d) && Math.abs(d) < 1e15) b.append((long) d);
                else b.append(v instanceof Float ? Double.parseDouble(v.toString()) : d);
            } else b.append(v);
            return;
        }
        if (v instanceof Map) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first) b.append(',');
                first = false;
                nl(b, ind, lv + 1);
                quote(b, String.valueOf(e.getKey()));
                b.append(ind < 0 ? ":" : ": ");
                put(b, e.getValue(), ind, lv + 1);
            }
            if (!first) nl(b, ind, lv);
            b.append('}');
            return;
        }
        if (v instanceof Iterable) {
            b.append('[');
            boolean first = true;
            for (Object o : (Iterable<?>) v) {
                if (!first) b.append(',');
                first = false;
                nl(b, ind, lv + 1);
                put(b, o, ind, lv + 1);
            }
            if (!first) nl(b, ind, lv);
            b.append(']');
            return;
        }
        quote(b, v.toString());
    }

    private static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20 || c == '\u2028' || c == '\u2029') b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
    }

    // ---------------------------------------------------------------- 取值

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int k = 0; k + 1 < kv.length; k += 2) m.put(String.valueOf(kv[k]), kv[k + 1]);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : new LinkedHashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> arr(Object v) {
        return v instanceof List ? (List<Object>) v : new ArrayList<Object>();
    }

    public static String str(Map<String, Object> m, String k, String def) {
        Object v = m.get(k);
        return v == null ? def : v instanceof String ? (String) v : String.valueOf(v);
    }

    public static double num(Map<String, Object> m, String k, double def) {
        Object v = m.get(k);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try { return Double.parseDouble((String) v); } catch (NumberFormatException e) { return def; }
        }
        return def;
    }

    public static boolean bool(Map<String, Object> m, String k, boolean def) {
        Object v = m.get(k);
        return v instanceof Boolean ? (Boolean) v : v instanceof String ? "true".equals(v) : def;
    }
}
