package com.car.talk;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 一款车的配置：车外喇叭怎么连，车外日志里哪一行是什么信号，方向盘键接不接。一份一个 JSON，写法见 docs/cars.md。
 * 只管读懂和核对，不碰系统，可以单独测试。
 *
 * 配置会在车主之间传来传去，来的一律当成信不过的：每一项都查，不认得的项丢掉。
 * 里面不能带命令、正则、服务名，地址只能是车里的，免得有人拿它让车去连外面。
 */
final class CarFile {
    /** 用到了四个门、后备箱、车窗这些的写成 2，1.9 以前的不认得它们，会提示先更新软件；别的还写 1 */
    static final int FORMAT = 2, MOST = 64 << 10;
    private static final int RULES = 64, SIGNALS = 80;
    /** 车外一条命令写得下多少：听哪几个程序；刚接上时去旧日志里找的词，很少打的、一直在打的 */
    private static final int SOURCES = 150, SELDOM = 180, OFTEN = 130;

    final String id, name, brief, author, note;
    /** 哪天的，像 20261228。数字大的是新的 */
    final int rev;
    /** 哪几种车机用过，对的是 Build.MODEL */
    final List<String> models;

    /** 车外喇叭 */
    final String host, user, device, dir;
    final int port, vol, frag, wake, hd;
    final boolean hiss;
    /** 登录车外系统要密码。密码不写在文件里，导入的人自己填 */
    final boolean locked;
    /** false = 车外喇叭怎么连还没在这款车上试通过，写的地址是猜的：连得上就用，连不上时声音在车里放 */
    final boolean ready;

    /** 方向盘语音键：长城的按键服务，和键的编号。0 = 这款车不接 */
    final int wheel;

    final List<Rule> rules;
    /** 导入以后听到了就用上的信号，和识别出来的是同一种写法 */
    final JSONArray signals;
    /** 平台适配服务只读 getData 映射（可选）：补上日志里不报的车身/能耗/灯光等状态 */
    final List<AdpRule> adp;
    /** QNX fdbus_can_service 只读信号映射（可选）：只订阅这里列出的信号 ID */
    final List<FcanRule> fcan;
    /** 日志里刷屏的词，识别和记录时跳过 */
    final List<String> noise;

    /** 转向灯灭多久算关了；两边一起闪多久算双闪；车门锁变了，等防盗多久；灯最多比车门锁早亮多久；锁车时没关好的，等多久再提醒 */
    final long dark, hazard, ask, flash, ajar;

    /** 听哪几个程序，逗号隔开；also 里的只拿来看、记日志，刚接上时不去旧日志里找 */
    final String sources, also;
    /** 刚接上时去旧日志里找的词：很少打的一份，一直在打的一份 */
    final String[] past;

    private CarFile(JSONObject o) throws IOException {
        if (o.optInt("format") > FORMAT) throw new IOException("配置来自更高版本，请先更新软件");
        if (o.optInt("format") < 1) throw new IOException("这不是车型配置文件");
        id = safe(o, "id", "[a-z0-9][a-z0-9-]{2,47}", null, "编号");
        name = text(o, "name", 40);
        if (name.length() == 0) throw new IOException("配置缺少车型名称");
        String s = text(o, "short", 12);
        brief = s.length() > 0 ? s : name.length() > 12 ? name.substring(0, 12) : name;
        author = text(o, "author", 30);
        note = text(o, "note", 300);
        rev = number(o, "rev", 1, 99999999, 1);
        models = words(o.optJSONArray("models"), 20, "[^<>\"&\\p{Cntrl}]{1,60}", "车机型号");

        JSONObject k = o.optJSONObject("speaker");
        if (k == null) k = new JSONObject();
        host = safe(k, "host", "\\d{1,3}(\\.\\d{1,3}){3}", ChannelConfig.HOST, "车外系统地址");
        if (!inside(host)) throw new IOException("车外系统的地址 " + host + " 不是车内地址");
        port = number(k, "port", 1, 65535, 23);
        user = safe(k, "user", "[\\w.-]{1,32}", "root", "登录名");
        /* 1.9.1 导出的可能是空的，当没写 */
        device = k.optString("device").trim().length() == 0 ? ChannelConfig.DEVICE : safe(k, "device", "[0-9A-Za-z:_-]{1,24}", null, "播放设备");
        vol = number(k, "vol", 10, 100, 100);
        frag = number(k, "frag", 0, 4096, ChannelConfig.FRAG);
        dir = safe(k, "dir", "/(?:tmp|var|mnt|data|fs|dev/shmem|usr/nfs_share)(?:/[\\w.-]+)*/?", ChannelConfig.DIR, "共享目录");
        if (dir.contains("..") || dir.length() > 60) throw new IOException("共享目录格式不对");
        wake = number(k, "wake", 0, 2500, 1000);
        hd = number(k, "hd", 0, 2, 0);
        hiss = k.optBoolean("hiss");
        locked = k.optBoolean("locked");
        ready = k.optBoolean("ready", true);

        k = o.optJSONObject("wheel");
        wheel = k == null || !"gwm".equals(k.optString("type")) ? 0 : number(k, "key", 1, 99999, 1005);

        noise = words(o.optJSONArray("noise"), 20, "[\\w .:/-]{4,40}", "刷屏的词");
        k = o.optJSONObject("timing");
        if (k == null) k = new JSONObject();
        dark = number(k, "dark", 400, 5000, 1200);
        hazard = number(k, "hazard", 1000, 10000, 2500);
        ask = number(k, "ask", 300, 5000, (int) LockRule.ASK);
        flash = number(k, "flash", 500, 6000, (int) LockRule.FLASH);
        ajar = number(k, "ajar", 500, 20000, (int) SceneLogic.AJAR);

        List<Rule> l = new ArrayList<Rule>();
        JSONArray a = o.optJSONArray("lines");
        if (a != null && a.length() > RULES) throw new IOException("日志规则最多 " + RULES + " 条");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject r = a.optJSONObject(i);
            try {
                if (r == null) throw new IOException("格式不对");
                l.add(new Rule(r, l));
            } catch (IOException e) { throw new IOException("第 " + (i + 1) + " 条日志规则：" + e.getMessage()); }
        }
        rules = Collections.unmodifiableList(l);
        signals = signals(o.optJSONArray("signals"));
        adp = adp(o.optJSONArray("adp"));
        fcan = fcan(o.optJSONArray("fcan"));

        Set<String> from = new LinkedHashSet<String>(), more = new LinkedHashSet<String>(), seldom = new LinkedHashSet<String>(), often = new LinkedHashSet<String>();
        for (Rule r : rules) {
            (r.what.length() > 0 || r.find.length() > 0 ? from : more).add(r.prog);
            if (r.find.length() > 0) (r.often ? often : seldom).add(r.find);
        }
        more.removeAll(from);
        sources = join(from, ",", SOURCES);
        also = join(more, ",", SOURCES - sources.length());
        past = new String[]{join(seldom, "|", SELDOM), join(often, "|", OFTEN)};
        if (count(sources) + count(also) < from.size() + more.size()) throw new IOException("程序太多");
    }

    static CarFile read(String text) throws IOException {
        if (text == null || text.length() > MOST) throw new IOException("文件太大，不是车型配置");
        try { return new CarFile(new JSONObject(text.startsWith("\ufeff") ? text.substring(1) : text)); }
        catch (JSONException e) { throw new IOException("这不是车型配置文件"); }
    }

    // ---------------------------------------------------------------- 写回去

    /** 只写认得的项，不认得的不会跟着传下去 */
    JSONObject json() {
        try {
            JSONObject o = new JSONObject().put("format", format()).put("id", id).put("name", name).put("short", brief).put("rev", rev);
            if (author.length() > 0) o.put("author", author);
            if (note.length() > 0) o.put("note", note);
            o.put("models", new JSONArray(models));
            JSONObject k = new JSONObject().put("host", host).put("port", port).put("user", user).put("device", device).put("vol", vol).put("frag", frag).put("dir", dir).put("wake", wake);
            if (hd > 0) k.put("hd", hd);
            if (hiss) k.put("hiss", true);
            if (locked) k.put("locked", true);
            if (!ready) k.put("ready", false);
            o.put("speaker", k);
            if (wheel > 0) o.put("wheel", new JSONObject().put("type", "gwm").put("key", wheel));
            o.put("timing", new JSONObject().put("dark", dark).put("hazard", hazard).put("ask", ask).put("flash", flash).put("ajar", ajar));
            JSONArray a = new JSONArray();
            for (Rule r : rules) a.put(r.json());
            o.put("lines", a).put("signals", signals);
            JSONArray ad = new JSONArray();
            for (AdpRule r : adp) ad.put(r.json());
            if (ad.length() > 0) o.put("adp", ad);
            JSONArray fc = new JSONArray();
            for (FcanRule r : fcan) fc.put(r.json());
            if (fc.length() > 0) o.put("fcan", fc);
            return o.put("noise", new JSONArray(noise));
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private int format() {
        for (Rule r : rules) if (Topic.part(r.what)) return 2;
        for (int i = 0; i < signals.length(); i++) if (Topic.part(signals.optJSONObject(i).optString("topic"))) return 2;
        return 1;
    }

    /** 不用识别就认得的，给人看的名字 */
    List<String> knows() {
        Set<String> l = new LinkedHashSet<String>();
        for (Rule r : rules) for (int i = 0; i < WHAT.length; i++) if (WHAT[i].equals(r.what)) l.add(CALL[i]);
        for (int i = 0; i < signals.length(); i++) {
            Topic t = Topic.of(signals.optJSONObject(i).optString("topic"));
            if (t != null) l.add(t.name.endsWith("转灯") ? "转向灯" : t.name.endsWith("挡") ? "挡位" : t.name.endsWith("车门") ? "车门" : t.name.endsWith("车窗") ? "车窗" : t.name);
        }
        // 车型配置里的只读 adp / fcan 映射也算自带信号（主题归一到中文名，展示项直接列名称）
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 0) {
                for (AdpRule r : adp) addKnowLabel(l, r.what, r.show);
            } else {
                for (FcanRule r : fcan) addKnowLabel(l, r.what, r.show);
            }
        }
        return new ArrayList<String>(l);
    }

    /** 不用识别就认得这一种信号（Topic 的编号） */
    boolean covers(String topic) {
        String w = Topic.gear(topic) ? "gear" : "low".equals(topic) ? "battery" : topic;
        for (Rule r : rules) if (r.what.equals(w) && !(w.equals("gear") && r.bare()) || w.equals("hazard") && r.what.equals("left")) return true;
        for (AdpRule r : adp) if (r.what.equals(w)) return true;
        for (FcanRule r : fcan) if (r.what.equals(w)) return true;
        return false;
    }

    /** 写到了这一种信号：规则认得，或者带着识别出来的 */
    boolean has(String topic) {
        for (int i = 0; i < signals.length(); i++) if (signals.optJSONObject(i).optString("topic").equals(topic)) return true;
        return covers(topic);
    }

    // ---------------------------------------------------------------- 配置里带的信号，和记忆库

    /** 从来没写过是哪款车的，都是 1.9.0 以前自带的，那时只有坦克 400 */
    static final String FIRST = "tank400-hi4t-2024";

    /** 放进记忆库的样子。@param built 软件自带的这份；别人做的，信号都算别的车主认出来的 */
    JSONArray seeds(boolean built) {
        JSONArray a = new JSONArray();
        try { for (int i = 0; i < signals.length(); i++) a.put(new JSONObject(signals.getJSONObject(i).toString()).put("cfg", id).put("from", built ? "built" : "seed")); }
        catch (JSONException e) { throw new IllegalStateException(e); }
        return a;
    }

    /** 记忆库里的这一条是跟着别的配置来的，和现在这款车没关系 */
    boolean foreign(JSONObject o) { return o.optString("from").matches("built|seed") && !id.equals(o.optString("cfg", FIRST)); }

    /**
     * 在这份的基础上做一份新的：连接参数用现在的，加上自己识别到的信号。
     * 自己识别过的比原来的规则准，那几条规则就不带了，别人导入以后也照识别的来。
     */
    CarFile with(String id, String name, int rev, String model, JSONObject speaker, JSONArray learned) throws IOException, JSONException {
        List<String> mine = new ArrayList<String>();
        for (int i = 0; i < learned.length(); i++) mine.add(learned.getJSONObject(i).getString("topic"));
        JSONArray lines = new JSONArray(), sigs = new JSONArray(), ad = new JSONArray(), fc = new JSONArray();
        for (Rule r : rules) if (!mine.contains(r.what.equals("gear") ? SignalMatch.REVERSE : r.what.equals("battery") ? "low" : r.what)) lines.put(r.json());
        for (AdpRule r : adp) if (!mine.contains(r.what.equals("battery") ? "low" : r.what)) ad.put(r.json());
        for (FcanRule r : fcan) if (!mine.contains(r.what.equals("battery") ? "low" : r.what)) fc.put(r.json());
        for (int i = 0; i < signals.length(); i++) if (!mine.contains(signals.getJSONObject(i).getString("topic"))) sigs.put(signals.getJSONObject(i));
        for (int i = 0; i < learned.length(); i++) sigs.put(learned.getJSONObject(i));
        boolean same = name.equals(this.name);
        model = model.replaceAll("[<>\"&\\p{Cntrl}]+", " ").trim();
        JSONObject body = json().put("id", id).put("name", name).put("short", same ? brief : "").put("rev", rev).put("author", "").put("note", same ? note : "基于「" + this.name + "」").put("models", model.length() == 0 || model.length() > 60 ? new JSONArray() : new JSONArray().put(model))
                .put("speaker", speaker).put("lines", lines).put("signals", sigs);
        if (ad.length() > 0) body.put("adp", ad); else body.remove("adp");
        if (fc.length() > 0) body.put("fcan", fc); else body.remove("fcan");
        return read(body.toString());
    }

    /** 这种车机用过 */
    boolean fits(String model) { return models.contains(model); }

    // ---------------------------------------------------------------- 一条规则

    /** 后面的和 {@link Topic#PARTS} 一样 */
    static final String[] WHAT = {"lock", "guard", "power", "gear", "speed", "left", "right", "belt", "door", "charge", "battery",
            "doorfl", "doorfr", "doorrl", "doorrr", "trunk", "hood", "winfl", "winfr", "winrl", "winrr", "roof"};
    private static final String[] CALL = {"车门锁", "防盗", "电源", "挡位", "车速", "转向灯", "转向灯", "安全带", "车门", "充电枪", "电量",
            "车门", "车门", "车门", "车门", "后备箱", "引擎盖", "车窗", "车窗", "车窗", "车窗", "天窗"};
    private static final List<String> BOTH = Arrays.asList("lock", "guard", "left", "right", "belt", "door", "charge");
    /** 只有开、关两种样子 */
    private static boolean both(String what) { return BOTH.contains(what) || Topic.part(what); }
    private static final String[] GEARS = {"P", "R", "N", "D"};

    /** 哪个程序打的哪一行、里面哪个数，说的是什么 */
    static final class Rule {
        /** 说的是哪一样。空的只拿来看、记日志，名字是 show */
        final String what, show, unit, prog, find;
        final Line line;
        /** 后备的：同一样有别的规则听到过，就不用它 */
        final boolean spare, often;
        /** 声浪跟随行车。speed 实时车速，brake 刹车开关，brakePct 和 gas 踏板百分比，gear 变速箱编码，manual 手动挡序号 */
        final String live;
        final Some manual;
        final double scale;
        /** 同一样东西的规则共用一个号：一行里先对上的那条说了算 */
        final int slot;
        private final String note;
        private final Map<String, Some> is = new LinkedHashMap<String, Some>(), when = new LinkedHashMap<String, Some>();

        private Rule(JSONObject o, List<Rule> before) throws IOException {
            what = o.optString("what");
            show = text(o, "show", 12);
            if (show.length() == 0 ? !Arrays.asList(WHAT).contains(what) : what.length() > 0) throw new IOException("未知类型「" + what + "」");
            unit = text(o, "unit", 8);
            note = text(o, "note", 120);
            prog = safe(o, "prog", "[\\w.-]{2,40}", null, "程序名");
            line = new Line(o.optString("line"));
            spare = o.optBoolean("spare");
            often = o.optBoolean("often");
            live = what.length() > 0 ? "" : o.optBoolean("live") ? "speed" : o.optString("live").matches("brake|brakePct|gas|gear|manual") ? o.optString("live") : "";
            manual = what.equals("gear") && o.has("manual") ? new Some(o.optString("manual")) : null;
            scale = o.optDouble("scale", 1);
            if (!(scale > 0 && scale <= 1000)) throw new IOException("倍数要在 0 到 1000 之间");
            find = o.has("find") ? safe(o, "find", "[\\w= .:-]{0,40}", "", "要找的词") : what.length() == 0 ? "" : line.name();
            for (String k : what.equals("power") ? new String[]{"off", "acc", "on"} : what.equals("gear") ? GEARS : both(what) ? new String[]{"on", "off"} : new String[0]) if (o.has(k)) is.put(k, new Some(o.optString(k)));
            if ((both(what) || what.equals("power")) && !(is.containsKey("on") && is.containsKey("off"))) throw new IOException("on 和 off 都要写");
            if (what.equals("gear") && !is.isEmpty() && !is.containsKey("R")) throw new IOException("挡位至少要写 R");
            JSONObject f = o.optJSONObject("if");
            for (Iterator<String> i = f == null ? Collections.<String>emptyList().iterator() : f.keys(); i.hasNext(); ) {
                String k = i.next();
                if (!line.has(k)) throw new IOException("if 里的 " + (k.length() > 8 ? k.substring(0, 8) : k) + " 在 line 里没有");
                when.put(k, new Some(f.optString(k)));
            }
            int n = before.size();
            for (Rule r : before) if (r.what.equals(what) && r.show.equals(show)) { n = r.slot; break; }
            slot = n;
        }

        /** 旁边那几个数对不对得上，像「有效」是 1 */
        boolean fits(String[] v) {
            for (Map.Entry<String, Some> e : when.entrySet()) if (!e.getValue().has(v[Line.NAMES.indexOf(e.getKey())])) return false;
            return true;
        }
        /** 这个数说的是 on 还是 off，挡位是 P R N D。都不是返回空 */
        String of(String v) {
            for (Map.Entry<String, Some> e : is.entrySet()) if (e.getValue().has(v)) return e.getKey();
            return "";
        }
        /** 这条只报挡位的数字，没说哪个数是哪个挡 */
        boolean bare() { return is.isEmpty(); }

        private JSONObject json() throws JSONException {
            JSONObject o = new JSONObject();
            if (what.length() > 0) o.put("what", what); else o.put("show", show);
            if (unit.length() > 0) o.put("unit", unit);
            o.put("prog", prog).put("line", line.text);
            for (Map.Entry<String, Some> e : is.entrySet()) o.put(e.getKey(), e.getValue().text);
            if (!when.isEmpty()) {
                JSONObject f = new JSONObject();
                for (Map.Entry<String, Some> e : when.entrySet()) f.put(e.getKey(), e.getValue().text);
                o.put("if", f);
            }
            if (scale != 1) o.put("scale", scale);
            if (spare) o.put("spare", true);
            if (often) o.put("often", true);
            if (manual != null) o.put("manual", manual.text);
            if (live.length() > 0) o.put("live", live.equals("speed") ? (Object) true : live);
            if (!find.equals(what.length() == 0 ? "" : line.name())) o.put("find", find);
            if (note.length() > 0) o.put("note", note);
            return o;
        }
    }

    /** 一组数：1、2-9、5,8、1+ */
    static final class Some {
        private static final Pattern FORM = Pattern.compile("\\d{1,9}(?:-\\d{1,9}|\\+)?(?:,\\d{1,9}(?:-\\d{1,9}|\\+)?){0,15}");
        final String text;
        private final double[] lo, hi;

        Some(String s) throws IOException {
            text = s.replace(" ", "");
            if (!FORM.matcher(text).matches()) throw new IOException("「" + (s.length() > 20 ? s.substring(0, 20) + "…" : s) + "」要写成 1、2-9、5,8 或 1+");
            String[] p = text.split(",");
            lo = new double[p.length];
            hi = new double[p.length];
            for (int i = 0; i < p.length; i++) {
                String[] r = p[i].split("-");
                lo[i] = Double.parseDouble(r[0].replace("+", ""));
                hi[i] = p[i].endsWith("+") ? Double.MAX_VALUE : Double.parseDouble(r[r.length - 1]);
            }
        }
        boolean has(String v) {
            double x = value(v);
            for (int i = 0; i < lo.length; i++) if (x >= lo[i] && x <= hi[i]) return true;
            return false;
        }
    }
    static double value(String v) {
        try { return v == null ? Double.NaN : Double.parseDouble(v); } catch (NumberFormatException e) { return Double.NaN; }
    }
    /** 给人看的数：乘上倍数，最多两位小数 */
    static String neat(String v, double scale) {
        if (scale == 1 && v.indexOf('.') < 0) return v;
        return new java.math.BigDecimal(value(v) * scale).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replaceAll("^0\\.0+$", "0");
    }

    /**
     * 一行日志的样子。比正则简单，写得再怪也不会卡住：
     *   {v} 要的那个数，{a} {b} {c} 是旁边的几个，给 if 用；# 随便一个数；* 随便什么；最后的 $ 是这一行到此为止。
     * 其余的字照原样出现才算，从一行的哪里开始都行。
     */
    static final class Line {
        static final String NAMES = "vabc";
        final String text;
        /** 用 * 隔开的几段。每段里是字，或者数字：要记到哪一格，-1 不记 */
        private final List<Object[]> parts = new ArrayList<Object[]>();
        private final boolean end;
        /** 最长的那串字，一行里没有它就不用细看 */
        private final String key;

        Line(String s) throws IOException {
            text = s;
            if (s.length() < 5 || s.length() > 200) throw new IOException("line 要写 5 到 200 个字");
            for (char c : s.toCharArray()) if (c < ' ') throw new IOException("line 里有控制字符");
            end = s.endsWith("$");
            if (end) s = s.substring(0, s.length() - 1);
            List<Object> seg = new ArrayList<Object>();
            StringBuilder b = new StringBuilder();
            String best = "", seen = "";
            for (int i = 0; i <= s.length(); i++) {
                char c = i < s.length() ? s.charAt(i) : '*';
                if (c != '*' && c != '#' && c != '{') { b.append(c); continue; }
                if (b.length() > 0) {
                    if (b.length() > best.length()) best = b.toString();
                    seg.add(b.toString());
                    b.setLength(0);
                }
                if (c == '*') {
                    if (!seg.isEmpty()) parts.add(seg.toArray());
                    seg.clear();
                    continue;
                }
                if (!seg.isEmpty() && seg.get(seg.size() - 1) instanceof Integer) throw new IOException("两个数不能挨着");
                if (c == '#') { seg.add(-1); continue; }
                int n = i + 2 < s.length() && s.charAt(i + 2) == '}' ? NAMES.indexOf(s.charAt(i + 1)) : -1;
                if (n < 0 || seen.indexOf(s.charAt(i + 1)) >= 0) throw new IOException("大括号里只能是 v a b c，各写一次");
                seen += s.charAt(i + 1);
                seg.add(n);
                i += 2;
            }
            if (seen.indexOf('v') < 0) throw new IOException("line 里要用 {v} 标出是哪个数");
            if (best.trim().length() < 4) throw new IOException("line 里固定的文字太少");
            if (parts.size() > 8) throw new IOException("* 太多");
            key = best;
        }

        boolean has(String name) { return name.length() == 1 && NAMES.contains(name) && text.contains("{" + name + "}"); }

        /** 里面最长的一个词，拿去旧日志里找 */
        private String name() {
            String best = "";
            for (String w : text.replaceAll("\\{.\\}", "#").split("[^A-Za-z_]+")) if (w.length() > best.length()) best = w;
            return best.length() < 4 || best.length() > 40 ? "" : best;
        }

        /** @return 那几个数 {v, a, b, c}，没写的是 null；整个是 null 就是对不上 */
        String[] read(String s) {
            if (!s.contains(key)) return null;
            int stop = s.length(), at = 0;
            while (stop > 0 && s.charAt(stop - 1) <= ' ') stop--;
            String[] v = new String[4];
            for (int i = 0; i < parts.size() && at >= 0; i++) at = find(parts.get(i), s, at, stop, end && i == parts.size() - 1, v);
            return at < 0 ? null : v;
        }

        /** 从 at 往后找头一处对得上的。@return 到哪里为止，-1 = 没有 */
        private static int find(Object[] p, String s, int at, int stop, boolean last, String[] v) {
            for (int i = at; i < stop; i++) {
                if (p[0] instanceof String) {
                    i = s.indexOf((String) p[0], i);
                    if (i < 0) return -1;
                } else if (i > 0 && digit(s, i - 1)) continue;            // 别从一个数的中间开始
                int to = match(p, s, i, stop, v);
                if (to >= 0 && (!last || to == stop)) return to;
            }
            return -1;
        }
        private static int match(Object[] p, String s, int at, int stop, String[] v) {
            for (Object x : p) {
                if (x instanceof String) {
                    if (!s.startsWith((String) x, at)) return -1;
                    at += ((String) x).length();
                    if (at > stop) return -1;
                    continue;
                }
                int from = at;
                if (at < stop && s.charAt(at) == '-') at++;
                if (at >= stop || !digit(s, at)) return -1;
                while (at < stop && digit(s, at)) at++;
                if (at + 1 < stop && s.charAt(at) == '.' && digit(s, at + 1)) { at++; while (at < stop && digit(s, at)) at++; }
                if (at - from > 20) return -1;
                if ((Integer) x >= 0) v[(Integer) x] = s.substring(from, at);
            }
            return at;
        }
        private static boolean digit(String s, int i) { return s.charAt(i) >= '0' && s.charAt(i) <= '9'; }
    }

    // ---------------------------------------------------------------- 识别出来的信号，和规则是不是同一行

    /**
     * 识别出来的信号读到 value 时，这款车的规则说是什么（on、off、P……）。不是同一行、不是同一个数返回 null，认不得这个数是空。
     * @param key log: 开头的写法，见 SignalMatch
     */
    String says(String what, String key, String value) { return says(what, key, value, null); }
    /** @param other 是同一行、读的却是别的数时返回什么 */
    private String says(String what, String key, String value, String other) {
        int cut = key.indexOf(' '), at = key.lastIndexOf('@');
        if (!key.startsWith("log:") || cut < 0 || at < cut || !key.substring(at + 1).matches("\\d{1,2}")) return null;
        int n = Integer.parseInt(key.substring(at + 1));
        String mark = "987654321";
        StringBuilder b = new StringBuilder();
        for (char c : key.substring(cut + 1, at).toCharArray()) if (c != '#') b.append(c); else b.append(n-- == 0 ? mark : "0");
        for (Rule r : rules) {
            if (!r.what.equals(what) || r.spare || r.bare() || !key.startsWith("log:" + r.prog + " ")) continue;
            String[] v = r.line.read(b.toString());
            if (v != null) return mark.equals(v[0]) ? r.of(value.split("\\|")[0]) : other;
        }
        return null;
    }

    /** 识别出来的这一条，是不是规则里的那一个数：TRUE 意思也一样，FALSE 意思不同、或者是同一行里别的数，null 规则不认得这一行 */
    Boolean same(String topic, String key, String on) {
        String gear = "";
        for (String[] k : Sig.GEARS) if (k[0].equals(topic)) gear = k[1];
        String say = topic.equals("low") || topic.equals("power") ? null : says(gear.length() > 0 ? "gear" : topic, key, on, "");
        return say == null ? null : say.equals(gear.length() > 0 ? gear : "on");
    }

    /** 识别出来的锁车信号和规则说的是同一行：TRUE 方向也一样，FALSE 正好相反，null 说不上 */
    Boolean agrees(String key, String on, String off) {
        String a = says("lock", key, on), b = says("lock", key, off);
        return "on".equals(b) ? Boolean.FALSE : "on".equals(a) && "off".equals(b) ? Boolean.TRUE : null;
    }

    // ---------------------------------------------------------------- 核对

    /** 车里的地址。193.18 是长城车机和车外系统之间用的 */
    static boolean inside(String ip) {
        if (ip == null) return false;
        int[] n = new int[4];
        String[] p = ip.split("\\.");
        if (p.length != 4) return false;
        try {
            for (int i = 0; i < 4; i++) {
                n[i] = Integer.parseInt(p[i]);
                if (n[i] < 0 || n[i] > 255) return false;
            }
        } catch (NumberFormatException e) { return false; }
        return n[0] == 10 || n[0] == 127 || n[0] == 172 && n[1] >= 16 && n[1] < 32 || n[0] == 192 && n[1] == 168 || n[0] == 169 && n[1] == 254 || n[0] == 193 && n[1] == 18;
    }

    private static final Pattern PLACE = Pattern.compile("set:(?:global|system|secure)/[\\w.-]{1,80}|act:[\\w.]{3,120}|prop:[0-9a-f]{6,8}(?::\\d{1,10})?|screen|log:[^\\p{Cntrl}]{6,390}");
    private static JSONArray signals(JSONArray a) throws IOException {
        JSONArray l = new JSONArray();
        if (a != null && a.length() > SIGNALS) throw new IOException("信号最多 " + SIGNALS + " 个");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            String at = "第 " + (i + 1) + " 个信号";
            if (o == null || Topic.of(o.optString("topic")) == null) throw new IOException(at + "类型未知");
            String key = o.optString("key"), on = text(o, "on", 80), off = text(o, "off", 80);
            for (String k : key.split(SignalMatch.AND)) if (!PLACE.matcher(k).matches()) throw new IOException(at + "格式不对");
            double scale = o.optDouble("scale", 1);
            if (key.length() > 400 || !(scale > 0 && scale <= 1000)) throw new IOException(at + "格式不对");
            try {
                JSONObject c = new JSONObject().put("topic", o.optString("topic")).put("key", key).put("on", on).put("off", off);
                int hold = number(o, "hold", 0, 60000, 0);
                if (hold > 0) c.put("hold", hold);
                if (o.optBoolean("steady")) c.put("steady", true);
                if (scale != 1) c.put("scale", scale);
                if ("built".equals(o.optString("from"))) c.put("from", "built");
                for (String k : new String[]{"car", "name", "note"}) if (o.has(k)) c.put(k, text(o, k, 120));
                l.put(c);
            } catch (JSONException e) { throw new IOException(at + "格式不对"); }
        }
        return l;
    }

    // ---------------------------------------------------------------- 平台适配 getData 与 QNX CAN 信号映射（只读）

    /**
     * 平台适配服务 getData 的一条映射。非日志数据源：读数是适配服务返回的原样字符串（或去掉花括号数组后的第 index 项），
     * 按 on/off 解释成开/关，或按 live 解释成速度/踏板/挡位，或按 show 显示数值。仅放只读缓存键，绝不写车辆。
     */
    static final class AdpRule {
        final String key, what, show, unit, live, on, off, sep;
        /** >=0 时从 {a,b,...} 或 {a;b;...} 数组里取第 index 项；<0 表示整个字符串就是读数 */
        final int index;
        final long min, max;
        final int periodMs;
        /** 读数 → 给人看的中文说明（可选，用于驾驶模式、挡位等展示项），不填则直接显示数值+单位 */
        final Map<String, String> labels;

        AdpRule(JSONObject o) throws IOException {
            key = safe(o, "key", "[A-Za-z0-9_.]{4,80}", null, "适配键名");
            what = o.optString("what", "");
            show = text(o, "show", 12);
            unit = text(o, "unit", 8);
            live = o.optString("live", "");
            if (!live.matches("|speed|brake|brakePct|gas")) throw new IOException("适配 live 类型不对");
            if (what.length() == 0 && show.length() == 0 && live.length() == 0) throw new IOException("适配规则要写 what、show 或 live");
            if ((what.length() > 0 ? 1 : 0) + (show.length() > 0 ? 1 : 0) + (live.length() > 0 ? 1 : 0) > 1) throw new IOException("适配规则不能同时指定多个用途");
            if (what.length() > 0 && !Arrays.asList(WHAT).contains(what) && !"rpm".equals(what)) throw new IOException("未知适配类型「" + what + "」");
            on = o.has("on") ? safe(o, "on", "[A-Za-z0-9.,|_+ -]{0,40}", "", "on") : "";
            off = o.has("off") ? safe(o, "off", "[A-Za-z0-9.,|_+ -]{0,40}", "", "off") : "";
            if (isBoolTopic(what, live, show) && (on.length() == 0 || off.length() == 0)) throw new IOException("开关型适配规则必须写 on 和 off");
            index = o.has("index") ? number(o, "index", 0, 31, 0) : -1;
            sep = o.optString("sep", "").equals(";") ? ";" : ",";
            long mn = o.has("min") ? o.optLong("min", 0) : -1000000L, mx = o.has("max") ? o.optLong("max", 0) : 1000000L;
            if (mn > mx || mn < -1000000 || mx > 1000000) throw new IOException("适配取值范围不对");
            min = mn; max = mx;
            periodMs = number(o, "period", 300, 60000, 1500);
            Map<String, String> lb = new LinkedHashMap<String, String>();
            JSONObject j = o.optJSONObject("labels");
            if (j != null) {
                java.util.Iterator<String> it = j.keys();
                int cnt = 0;
                while (it.hasNext() && cnt < 64) {
                    String k = it.next();
                    if (!k.matches("[A-Za-z0-9.,_-]{1,16}")) throw new IOException("适配 labels 键名格式不对");
                    String v = text(j, k, 12);
                    if (v.length() == 0 || v.contains("<") || v.contains(">")) throw new IOException("适配 labels 说明格式不对");
                    lb.put(k, v);
                    cnt++;
                }
            }
            labels = Collections.unmodifiableMap(lb);
        }

        /** 读数对应的语义标签，没有配置返回 null */
        String labelOf(String tok) { return labels.get(tok); }

        /** 从 getData 原始字符串中提取归一化读数；无法识别返回 null */
        String extract(String raw) {
            if (raw == null) return null;
            String s = raw.trim();
            if (s.length() == 0 || s.equalsIgnoreCase("null") || s.startsWith("<")) return null;
            if (index >= 0) {
                if (!s.startsWith("{") || !s.endsWith("}")) return null;
                String[] parts = s.substring(1, s.length() - 1).split(sep, -1);
                if (index >= parts.length) return null;
                s = parts[index].trim();
            }
            if (!s.matches("-?\\d+(\\.\\d+)?")) return null;
            double d = CarFile.value(s);
            if (!(d >= min && d <= max)) return null;
            return s;
        }

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject().put("key", key);
            if (what.length() > 0) o.put("what", what); else o.put("show", show);
            if (unit.length() > 0) o.put("unit", unit);
            if (live.length() > 0) o.put("live", live);
            if (on.length() > 0) o.put("on", on);
            if (off.length() > 0) o.put("off", off);
            if (index >= 0) o.put("index", index);
            if (!sep.equals(",")) o.put("sep", sep);
            if (min != -1000000L) o.put("min", min);
            if (max != 1000000L) o.put("max", max);
            o.put("period", periodMs);
            if (!labels.isEmpty()) o.put("labels", new JSONObject(labels));
            return o;
        }
    }

    /**
     * QNX fdbus_can_service 的一条信号映射。只订阅这里写明的正整数信号 ID，收到广播后把原始值字节当大端无符号整数，
     * 乘以 scale 加 offset 得到物理值（或开关阈值），供部位开合、油门/转速、实时车速等读取。严格只读，不发任何 CAN 写帧。
     */
    static final class FcanRule {
        final int id;
        final String what, show, unit, live, on, off;
        final double scale, offset;
        final boolean keepOff;
        /** 超过这么久没收到值就不信，毫秒 */
        final long staleMs;
        final int periodMs;

        FcanRule(JSONObject o) throws IOException {
            long lid = o.optLong("id", -1);
            if (lid <= 0 || lid > 0x7FFFFFFF) throw new IOException("CAN 信号编号必须是正整数");
            id = (int) lid;
            what = o.optString("what", "");
            show = text(o, "show", 12);
            unit = text(o, "unit", 8);
            live = o.optString("live", "");
            if (!live.matches("|speed|brake|brakePct|gas")) throw new IOException("CAN live 类型不对");
            if (what.length() == 0 && show.length() == 0 && live.length() == 0) throw new IOException("CAN 信号要写 what、show 或 live");
            if ((what.length() > 0 ? 1 : 0) + (show.length() > 0 ? 1 : 0) + (live.length() > 0 ? 1 : 0) > 1) throw new IOException("CAN 规则不能同时指定多个用途");
            if (what.length() > 0 && !Arrays.asList(WHAT).contains(what) && !"rpm".equals(what)) throw new IOException("未知 CAN 映射类型「" + what + "」");
            scale = o.has("scale") ? o.optDouble("scale", 1) : 1;
            offset = o.has("offset") ? o.optDouble("offset", 0) : 0;
            if (!(scale > 0 && scale <= 100000) || Double.isNaN(scale) || Math.abs(offset) > 100000 || Double.isNaN(offset)) throw new IOException("CAN 系数或偏移不对");
            on = o.has("on") ? safe(o, "on", "[A-Za-z0-9.,|_+ -]{0,40}", "", "on") : "";
            off = o.has("off") ? safe(o, "off", "[A-Za-z0-9.,|_+ -]{0,40}", "", "off") : "";
            if (isBoolTopic(what, live, show) && (on.length() == 0 || off.length() == 0)) throw new IOException("CAN 开关规则必须写 on 和 off");
            // keepOff=true：熄火（OFF）后仍需保留的安防类信号；默认 false 表示断电后暂停使用
            keepOff = o.optBoolean("keepOff", false);
            // can_service 对静态保持信号采用“订阅时发初始值，之后仅变化时推送”，因此默认不在线外按超时失效；
            // 只有显式配置了 stale（>0）的信号才按无广播时间窗口判失效（用于明确要求周期心跳的信号）。
            staleMs = o.has("stale") ? number(o, "stale", 0, 300000, 0) : 0L;
            periodMs = number(o, "period", 100, 10000, 250);
        }

        /** 值字节转物理数值（无符号大端 × scale + offset） */
        double physical(byte[] val) {
            long raw = unsignedBe(val);
            return raw < 0 ? Double.NaN : raw * scale + offset;
        }

        /** 把物理数值转成与 on/off 一致的字符串（整数去掉小数尾巴） */
        String token(double physical) {
            if (Double.isNaN(physical) || Double.isInfinite(physical)) return null;
            if (Math.abs(physical - Math.round(physical)) < 0.0001) return String.valueOf(Math.round(physical));
            return java.math.BigDecimal.valueOf(physical).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject().put("id", id);
            if (what.length() > 0) o.put("what", what); else o.put("show", show);
            if (unit.length() > 0) o.put("unit", unit);
            if (live.length() > 0) o.put("live", live);
            if (scale != 1) o.put("scale", scale);
            if (offset != 0) o.put("offset", offset);
            if (on.length() > 0) o.put("on", on);
            if (off.length() > 0) o.put("off", off);
            if (keepOff) o.put("keepOff", true);
            if (staleMs > 0) o.put("stale", (int) staleMs);
            o.put("period", periodMs);
            return o;
        }
    }

    /** 判断数值 token 是否匹配 "9|10" 或 "1+" 或 "1,2" 规格（规格由 | 分隔多个 Some） */
    static boolean matchesSpec(String spec, String tok) {
        if (spec == null || spec.length() == 0 || tok == null) return false;
        try {
            for (String part : spec.split("\\|")) if (new Some(part.trim()).has(tok)) return true;
        } catch (Exception ignore) { }
        return false;
    }

    private static boolean isBoolTopic(String what, String live, String show) {
        if (what.length() == 0 || live.length() > 0 || show.length() > 0) return false;
        return !("rpm".equals(what) || "speed".equals(what) || "battery".equals(what) || "gear".equals(what));
    }

    /** 无符号大端整数（1～4 字节；超过 4 字节不支持换算），空或过长返回 -1 */
    static long unsignedBe(byte[] b) {
        if (b == null || b.length == 0 || b.length > 4) return -1;
        long r = 0;
        for (byte x : b) r = (r << 8) | (x & 255L);
        return r;
    }

    private static List<AdpRule> adp(JSONArray a) throws IOException {
        List<AdpRule> l = new ArrayList<AdpRule>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; a != null && i < a.length(); i++) {
            if (i >= 64) throw new IOException("适配映射最多 64 条");
            JSONObject o = a.optJSONObject(i);
            if (o == null) throw new IOException("适配映射格式不对");
            AdpRule r = new AdpRule(o);
            if (!seen.add(r.key + "|" + r.index + "|" + r.what + "|" + r.show)) continue;
            l.add(r);
        }
        return Collections.unmodifiableList(l);
    }

    private static List<FcanRule> fcan(JSONArray a) throws IOException {
        List<FcanRule> l = new ArrayList<FcanRule>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; a != null && i < a.length(); i++) {
            if (i >= 64) throw new IOException("CAN 映射最多 64 条");
            JSONObject o = a.optJSONObject(i);
            if (o == null) throw new IOException("CAN 映射格式不对");
            FcanRule r = new FcanRule(o);
            String tag = r.id + "|" + r.what + "|" + r.show;
            if (!seen.add(tag)) continue;
            l.add(r);
        }
        return Collections.unmodifiableList(l);
    }

    private static void addKnowLabel(java.util.Set<String> l, String what, String show) {
        if (show != null && show.length() > 0) { l.add(show); return; }
        if ("rpm".equals(what)) { l.add("发动机转速"); return; }
        Topic t = Topic.of(what);
        if (t != null) {
            String n = t.name.endsWith("转灯") ? "转向灯" : t.name.endsWith("挡") ? "挡位" : t.name.endsWith("车门") ? "车门" : t.name.endsWith("车窗") ? "车窗" : t.name;
            l.add(n);
        }
    }

    private static String text(JSONObject o, String k, int most) {
        String s = o.optString(k).replaceAll("\\p{Cntrl}+", " ").trim();
        return s.length() > most ? s.substring(0, most) : s;
    }
    /** @param def 没写时用它，null = 非写不可 */
    private static String safe(JSONObject o, String k, String form, String def, String call) throws IOException {
        if (!o.has(k) && def != null) return def;
        String s = o.optString(k).trim();
        if (!s.matches(form)) throw new IOException(s.length() == 0 ? "缺少" + call : call + "格式不对");
        return s;
    }
    private static int number(JSONObject o, String k, int lo, int hi, int def) { return Math.max(lo, Math.min(hi, o.optInt(k, def))); }
    private static List<String> words(JSONArray a, int most, String form, String call) throws IOException {
        List<String> l = new ArrayList<String>();
        for (int i = 0; a != null && i < a.length(); i++) {
            String s = a.optString(i).trim();
            if (i >= most || !s.matches(form)) throw new IOException(call + (i >= most ? "太多了" : "格式不对"));
            l.add(s);
        }
        return Collections.unmodifiableList(l);
    }
    private static int count(String s) { return s.length() == 0 ? 0 : s.split(",").length; }
    private static String join(Set<String> l, String by, int most) {
        StringBuilder b = new StringBuilder();
        for (String s : l) if (b.length() + s.length() < most) b.append(b.length() > 0 ? by : "").append(s);
        return b.toString();
    }
}
