package com.cockpitlab.core.car;

import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * 一条规则：哪里的哪个数，说的是什么，怎么换算。写法见 docs/车型配置.md。
 * 有三种：从车外日志里取（prog、line），从车内总线上取（at、bit、len），向车机的适配服务问（key）。
 */
public final class Rule {
    public enum Kind { LOG, BUS, KEY }

    /** 换算的结果：不认识这个数，别管它；车上说没有这个数，要把原来的收回 */
    public static final double SKIP = Double.NaN, NONE = Double.POSITIVE_INFINITY;

    /** 在整份配置里排第几 */
    public final int no;
    public final Kind kind;
    public final What what;
    /** 后备的：同一样东西有更好的来源时不用它。guess 是还没核对过的，只在“车上读到的数据”里给人看 */
    public final boolean spare, guess;
    private final double scale, add, min, max;
    private final double[] with = new double[3];
    /** 一行对上了就是这个数，不用读 */
    private final Object is;
    private final Some bad;
    private final Some[] raws;
    private final Object[] vals;
    private final Some[] when = new Some[4];

    /** 有这一行就是这个数，行里没有别的数可读 */
    public boolean fixed() { return is != null; }

    /** 日志：哪个程序写的，那一行的样子 */
    public final String prog;
    public final Line line;
    /** 总线：报文的编号，从第几位起（字节 × 8 + 字节里第几位，最高位是 7），几位；同一个位置有几份时是第几份 */
    public final int at, bit, len, index;
    /** 旁边那几位说它有没有效，没有就是 null */
    public final Rule flag;
    /** 适配服务：问哪个键，几毫秒问一次。回答是“{1,0,0}”这样的，index 是第几个 */
    public final String key;
    public final int every;
    private final Some good;
    private final Map<String, Object> src;

    /** 只有位置、没有意思的（flag）what 是 null */
    Rule(Map<String, Object> o, int no, Kind kind, What beside) throws IOException {
        boolean log = kind == Kind.LOG;
        this.no = no;
        this.kind = kind;
        String w = Json.str(o, "what", "");
        what = beside != null ? null : What.of(w);
        if (what == null && beside == null) throw new IOException("不认识的信号“" + (w.length() > 20 ? w.substring(0, 20) : w) + "”");
        src = new LinkedHashMap<String, Object>();
        if (what != null) src.put("what", w);
        spare = flag(o, "spare");
        guess = flag(o, "try");
        is = what == null ? null : fixed(o.get("is"));
        if (log) {
            prog = text(o, "prog", "[\\w.-]{2,40}", "程序名");
            line = new Line(Json.str(o, "line", ""), is != null);
            src.put("prog", prog);
            src.put("line", line.text);
            at = bit = len = index = every = 0;
            flag = null;
            good = null;
            key = null;
        } else if (kind == Kind.KEY) {
            prog = null;
            line = null;
            key = text(o, "key", "(?:car|sys)(?:\\.[a-z0-9_]{1,48}){1,6}", "键名 key");
            if (OWN.matcher(key).find()) throw new IOException("不读 " + key + "，它和车主本人有关");
            at = bit = len = 0;
            index = whole(o, "index", 0, 15, 0);
            every = (int) (between(o, "every", 0.5, 300, 5) * 1000);
            flag = null;
            good = null;
            src.put("key", key);
            if (index > 0) src.put("index", index);
            if (o.containsKey("every")) src.put("every", neat(every / 1000.0));
        } else {
            prog = null;
            line = null;
            key = null;
            every = 0;
            at = beside != null ? 0 : Integer.parseInt(text(o, "at", "0x[0-7]?[0-9a-fA-F]{1,2}", "报文编号 at").substring(2), 16);
            bit = whole(o, "bit", 0, 511, -1);
            len = whole(o, "len", 1, 32, -1);
            index = whole(o, "index", 0, 15, 0);
            if (beside == null) src.put("at", "0x" + Integer.toHexString(at));
            src.put("bit", bit);
            src.put("len", len);
            if (index > 0) src.put("index", index);
            Object f = beside == null ? o.get("if") : null;
            if (f == null) { flag = null; good = null; }
            else {
                flag = new Rule(Json.obj(f), no, kind, what);
                good = new Some(Json.obj(f).get("is"));
                flag.src.put("is", good.text);
                src.put("if", flag.src);
            }
        }
        if (is != null) src.put("is", is);

        List<Some> r = new ArrayList<Some>();
        List<Object> v = new ArrayList<Object>();
        Map<String, Object> map = Json.obj(o.get("map")), both = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, Object> e : map.entrySet()) { r.add(new Some(e.getKey())); v.add(fixed(e.getValue())); }
        for (String k : new String[]{"on", "off"}) if (o.containsKey(k)) { Some x = new Some(o.get(k)); r.add(x); v.add(k.equals("on") ? 1.0 : 0.0); both.put(k, x.text); }
        if (!map.isEmpty() && !both.isEmpty()) throw new IOException("map 和 on、off 只能写一种");
        if (both.size() == 1) throw new IOException("on 和 off 都要写");
        if (r.size() > 32) throw new IOException("map 太长");
        // 是和不是的，没写就是 1 和 0
        if (what != null && is == null && r.isEmpty() && what.yes() && !o.containsKey("scale")) { r.add(new Some("1")); v.add(1.0); r.add(new Some("0")); v.add(0.0); }
        if (what != null && what.words != null && is == null && r.isEmpty()) throw new IOException("要用 map 写明哪个数是哪一种");
        raws = r.toArray(new Some[0]);
        vals = v.toArray();
        if (!map.isEmpty()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            for (int i = 0; i < raws.length; i++) m.put(raws[i].text, neat(vals[i]));
            src.put("map", m);
        }
        src.putAll(both);

        scale = number(o, "scale", 1);
        if (scale == 0 || Math.abs(scale) > 1000) throw new IOException("倍数 scale 要在 -1000 到 1000 之间，不能是 0");
        add = number(o, "add", 0);
        min = Math.max(number(o, "min", -1e12), what == null ? -1e12 : what.min);
        max = Math.min(number(o, "max", 1e12), what == null ? 1e12 : what.max);
        for (String k : new String[]{"scale", "add", "min", "max"}) if (o.containsKey(k)) src.put(k, neat(number(o, k, 0)));
        bad = o.containsKey("bad") ? new Some(o.get("bad")) : null;
        if (bad != null) src.put("bad", bad.text);
        if (log) {
            Map<String, Object> f = Json.obj(o.get("if")), p = Json.obj(o.get("with")), q = new LinkedHashMap<String, Object>(), s = new LinkedHashMap<String, Object>();
            for (Map.Entry<String, Object> e : f.entrySet()) { int i = slot(e.getKey(), "if"); when[i] = new Some(e.getValue()); q.put(e.getKey(), when[i].text); }
            for (String k : p.keySet()) {
                int i = slot(k, "with");
                if (i == 0) throw new IOException("with 里不用写 v，用 scale");
                with[i - 1] = number(p, k, 0);
                s.put(k, neat(number(p, k, 0)));
            }
            if (!q.isEmpty()) src.put("if", q);
            if (!s.isEmpty()) src.put("with", s);
        }
        if (spare) src.put("spare", true);
        if (guess) src.put("try", true);
        String n = CarFile.words(o, "note", 200);
        if (!n.isEmpty()) src.put("note", n);
    }

    /** 车架号、账号、位置这些不许读 */
    private static final Pattern OWN = Pattern.compile("(?:^|[._])(?:vin|uin|account|user|phone|tel|imei|imsi|iccid|token|password|location|gps|navi|address|contact|sn|serial)(?:$|[._])");

    private int slot(String k, String in) throws IOException {
        int i = k.length() == 1 ? Line.NAMES.indexOf(k) : -1;
        if (i < 0 || !line.has(k)) throw new IOException(in + " 里的 " + (k.length() > 8 ? k.substring(0, 8) : k) + " 在 line 里没有");
        return i;
    }

    /** 直接写明的那个值：文字的要在名单里，数要在范围里 */
    private Object fixed(Object o) throws IOException {
        if (o == null) return null;
        if (what.words != null) {
            if (!what.words.contains(String.valueOf(o))) throw new IOException(what.name + "只能写 " + what.words);
            return o;
        }
        if (o instanceof Boolean) return (Boolean) o ? 1.0 : 0.0;
        if (!(o instanceof Number) || ((Number) o).doubleValue() < what.min || ((Number) o).doubleValue() > what.max) throw new IOException(what.name + "要在 " + neat(what.min) + " 到 " + neat(what.max) + " 之间");
        return ((Number) o).doubleValue();
    }

    // ------------------------------------------------------------ 换算

    /** 一行日志里旁边的几个数合不合条件。不合的，这一行说的不是它 */
    public boolean fits(double[] x) {
        for (int i = 0; i < when.length; i++) if (when[i] != null && !when[i].has(x[i])) return false;
        return true;
    }

    /** 一行日志里取出来的四个数，条件都对就返回换算好的；x 是 {@link Line#read} 交出来的 */
    public double num(double[] x) {
        if (!fits(x)) return SKIP;
        if (is != null) return is instanceof Double ? (Double) is : SKIP;
        double more = add;
        for (int i = 0; i < with.length; i++) if (with[i] != 0) more += x[i + 1] * with[i];
        return of(x[0], more);
    }

    /** 总线上的原始数换算好的 */
    public double num(long raw) {
        if (raw < 0) return SKIP;
        // 全是 1 表示没有
        if (raws.length == 0 && len > 1 && raw == (1L << len) - 1) return NONE;
        return of(raw, add);
    }

    private double of(double raw, double more) {
        if (bad != null && bad.has(raw)) return NONE;
        if (raws.length > 0) {
            Object v = pick(raw);
            return v instanceof Double ? (Double) v : SKIP;
        }
        double v = raw * scale + more;
        // 乘 0.1 会带出一串 9，到小数点后 6 位为止
        return v >= min && v <= max ? Math.round(v * 1e6) / 1e6 : SKIP;
    }

    /** 适配服务的回答里要的那个数。“<null>”“{-1,-1}”这样没有的是 NONE：它每次说的都是现在的样子，说没有就是没有 */
    public double raw(String s) {
        if (s == null) return NONE;
        s = s.trim();
        if (s.startsWith("{") && s.endsWith("}")) {
            String[] p = s.substring(1, s.length() - 1).split(",", -1);
            if (index >= p.length) return NONE;
            s = p[index].trim();
        } else if (index > 0) return NONE;
        if (s.length() > 24 || !NUMBER.matcher(s).matches()) return NONE;
        return Double.parseDouble(s);
    }

    private static final Pattern NUMBER = Pattern.compile("-?\\d{1,12}(?:\\.\\d{1,10})?");

    /** 适配服务的回答换算好的。不认识的也当没有 */
    public double num(String s) {
        double raw = raw(s), v = raw == NONE ? NONE : of(raw, add);
        return v != v ? NONE : v;
    }

    public String word(String s) { double raw = raw(s); Object v = raw == NONE ? null : pick(raw); return v instanceof String ? (String) v : null; }

    private Object pick(double raw) {
        for (int i = 0; i < raws.length; i++) if (raws[i].has(raw)) return vals[i];
        return null;
    }

    /** 文字的那几种：这个数是哪个词，不认识返回 null */
    public String word(double[] x) {
        if (!fits(x)) return null;
        Object v = is != null ? is : pick(x[0]);
        return v instanceof String ? (String) v : null;
    }

    public String word(long raw) { Object v = raw < 0 ? null : pick(raw); return v instanceof String ? (String) v : null; }

    /** 旁边那几位说这个数有没有效。没写就是有效 */
    public boolean good(long bits) { return good == null || bits < 0 || good.has(bits); }

    // ------------------------------------------------------------ 总线上的位置

    /** 信号服务里的编号 */
    public int sid() { return at * 65536 + bit * (32 << 31 - Integer.numberOfLeadingZeros(len)) + len * 16 + index; }

    /** 从一条报文里取出原始数。最高位在前，往低位走，走完一个字节接下一个字节的最高位。报文不够长返回 -1 */
    public long raw(byte[] d, int off, int n) {
        long v = 0;
        int i = bit / 8, j = bit % 8;
        for (int c = 0; c < len; c++) {
            if (i >= n) return -1;
            v = v << 1 | d[off + i] >> j & 1;
            if (j-- == 0) { j = 7; i++; }
        }
        return v;
    }

    /** 从哪里来的，给人看：“日志 PRO 65537”“总线 0x111”“适配 car.basic.window_status 2” */
    public String from() {
        if (kind == Kind.KEY) return "适配 " + key + (index > 0 ? " " + index : "");
        return kind == Kind.BUS ? "总线 0x" + Integer.toHexString(at) : "日志 " + prog + (line.cast < 0 ? "" : " " + line.cast);
    }

    /** 这条规则的记号。从哪里取、怎么换算，改了一点就不一样 */
    public String mark() {
        Map<String, Object> m = new LinkedHashMap<String, Object>(src);
        for (String k : new String[]{"try", "spare", "note"}) m.remove(k);
        CRC32 c = new CRC32();
        try { c.update(Json.write(m).getBytes("UTF-8")); } catch (IOException e) { throw new IllegalStateException(e); }
        return what + "-" + String.format(Locale.US, "%08x", c.getValue());
    }

    /** 写回文件里的样子，只有认得的项 */
    Map<String, Object> json() { return src; }

    // ------------------------------------------------------------ 核对

    private static boolean flag(Map<String, Object> o, String k) throws IOException {
        Object v = o.get(k);
        if (v == null || v instanceof Boolean) return Boolean.TRUE.equals(v);
        throw new IOException(k + " 要写 true 或 false");
    }

    private static double number(Map<String, Object> o, String k, double def) throws IOException {
        Object v = o.get(k);
        if (v == null) return def;
        if (v instanceof Number && Math.abs(((Number) v).doubleValue()) <= 1e12) return ((Number) v).doubleValue();
        throw new IOException(k + " 要写一个数");
    }

    static double between(Map<String, Object> o, String k, double lo, double hi, double def) throws IOException {
        double v = number(o, k, def);
        if (o.containsKey(k) && (v < lo || v > hi)) throw new IOException(k + " 要在 " + neat(lo) + " 到 " + neat(hi) + " 之间");
        return v;
    }

    private static int whole(Map<String, Object> o, String k, int lo, int hi, int def) throws IOException {
        double v = number(o, k, def);
        if (v != Math.rint(v) || v < lo || v > hi) throw new IOException(o.containsKey(k) ? k + " 要在 " + lo + " 到 " + hi + " 之间" : "缺少 " + k);
        return (int) v;
    }

    static String text(Map<String, Object> o, String k, String form, String call) throws IOException {
        String s = Json.str(o, k, "").trim();
        if (!s.matches(form)) throw new IOException(s.isEmpty() ? "缺少" + call : call + "的写法不对");
        return s;
    }

    /** 1.0 写成 1 */
    static Object neat(Object v) { return v instanceof Double && (Double) v == Math.rint((Double) v) && Math.abs((Double) v) < 1e15 ? (Object) ((Double) v).longValue() : v; }
}
