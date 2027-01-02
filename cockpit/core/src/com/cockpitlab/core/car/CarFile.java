package com.cockpitlab.core.car;

import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一款车的配置：车外日志和车内总线怎么连，里面哪个数是什么，向适配服务问什么，还有这款车的几个尺寸。一款车一个 JSON，写法见 docs/车型配置.md。
 * 只管读懂和核对，不碰系统。
 *
 * 配置会在车主之间传来传去，来的一律当成信不过的：每一项都查，不认得的项丢掉。
 * 里面不能带命令、正则、密码，地址只能是车里的。读出来的数也要过 {@link What} 的上下限。
 */
public final class CarFile {
    public static final int FORMAT = 1, MOST = 64 << 10;
    /** 三种规则在文件里叫什么，顺序和 {@link #all} 一样 */
    static final String[] LISTS = {"lines", "bus", "keys"};
    private static final int LINES = 200, BUS = 100, KEYS = 60, RECORD = 60;

    public final String id, name, brief, author, note;
    /** 哪天的，像 20270101。数字大的是新的 */
    public final int rev;
    /** 用在哪几种车机上（Build.MODEL）；规则在哪几版车机系统上核对过（Build.DISPLAY） */
    public final List<String> models, builds;

    /** 车外日志的地址，“主机:端口”；总线的名字服务可能在哪 */
    public final String log;
    public final List<String> servers;
    /** 平时跟着读哪几个程序的日志；first 里的只在刚接上、还没弄清楚状况时看，它们写得太多 */
    public final List<String> follow, first;

    /** 仪表车速 = 实际 × shown[0] + shown[1]；方向盘转多少度，前轮转一度；前后轮隔几米；胎压正常在几到几巴；转速表的满刻度 */
    public final double[] shown, tyre;
    public final double steer, base;
    public final int top;

    public final List<Rule> lines, bus, keys;
    /** 日志里说正在放哪首歌的那一行，没有是 null */
    public final SongLine song;
    /** 采集时把这几个编号的报文原样记下来，用来找新的信号 */
    public final List<Integer> record;

    private CarFile(Map<String, Object> o) throws IOException {
        int f = (int) Json.num(o, "format", 0);
        if (f > FORMAT) throw new IOException("这份配置要更新的软件才能用，先更新");
        if (f < 1) throw new IOException("这不是车型配置");
        id = Rule.text(o, "id", "[a-z0-9][a-z0-9-]{2,47}", "编号 id");
        name = words(o, "name", 40);
        if (name.isEmpty()) throw new IOException("缺少车型的名字");
        String s = words(o, "short", 12);
        brief = s.isEmpty() ? name.length() > 12 ? name.substring(0, 12) : name : s;
        author = words(o, "author", 30);
        note = words(o, "note", 300);
        rev = (int) Rule.between(o, "rev", 1, 99999999, 1);
        models = list(o, "models", 20, "[^<>\"&\\p{Cntrl}]{1,60}", "车机型号");
        builds = list(o, "builds", 20, "[^<>\"&\\p{Cntrl}]{1,60}", "系统版本");

        Map<String, Object> k = Json.obj(o.get("link"));
        log = k.containsKey("log") ? place(Json.str(k, "log", "")) : "193.18.1.200:23";
        List<String> l = new ArrayList<String>();
        for (String x : list(k, "bus", 4, "[0-9.:]{9,21}", "总线的地址")) l.add(place(x));
        servers = Collections.unmodifiableList(l);
        follow = list(k, "follow", 12, "[A-Za-z0-9_]{2,40}", "程序名");
        first = list(k, "first", 6, "[A-Za-z0-9_]{2,40}", "程序名");

        k = Json.obj(o.get("car"));
        shown = pair(k, "shown", 0.5, 2, -10, 10, 1, 0);
        tyre = pair(k, "tyre", 0.5, 10, 0.5, 10, 1.9, 3.2);
        steer = Rule.between(k, "steer", 5, 40, 17);
        base = Rule.between(k, "base", 1.5, 6, 2.85);
        top = (int) Rule.between(k, "top", 3000, 10000, 6000);

        lines = rules(o, "lines", LINES, Rule.Kind.LOG, 0);
        bus = rules(o, "bus", BUS, Rule.Kind.BUS, lines.size());
        keys = rules(o, "keys", KEYS, Rule.Kind.KEY, lines.size() + bus.size());
        try { song = o.containsKey("song") ? new SongLine(Json.obj(o.get("song"))) : null; }
        catch (IOException e) { throw new IOException("正在放的歌：" + e.getMessage()); }
        List<Integer> r = new ArrayList<Integer>();
        for (String x : list(o, "record", RECORD, "0x[0-7]?[0-9a-fA-F]{1,2}", "报文编号")) r.add(Integer.parseInt(x.substring(2), 16));
        record = Collections.unmodifiableList(r);
    }

    private static List<Rule> rules(Map<String, Object> o, String key, int most, Rule.Kind kind, int from) throws IOException {
        List<Rule> l = new ArrayList<Rule>();
        List<Object> a = Json.arr(o.get(key));
        String call = kind == Rule.Kind.LOG ? "日志" : kind == Rule.Kind.BUS ? "总线" : "适配服务";
        if (a.size() > most) throw new IOException(call + "规则最多 " + most + " 条");
        for (int i = 0; i < a.size(); i++)
            try { l.add(new Rule(Json.obj(a.get(i)), from + i, kind, null)); }
            catch (IOException e) { throw new IOException("第 " + (i + 1) + " 条" + call + "规则：" + e.getMessage()); }
        return Collections.unmodifiableList(l);
    }

    public static CarFile read(String text) throws IOException { return of(parse(text)); }

    static CarFile of(Map<String, Object> o) throws IOException { return new CarFile(o); }

    static Map<String, Object> parse(String text) throws IOException {
        if (text == null || text.length() > MOST) throw new IOException("文件太大，不是车型配置");
        try { return Json.parseObj(text); }
        catch (Json.ParseError e) { throw new IOException("这不是车型配置"); }
    }

    /** 网上那份目录 */
    static List<Object> list(String text) throws IOException {
        try { return Json.arr(Json.parse(text)); }
        catch (Json.ParseError e) { throw new IOException("回答看不懂"); }
    }

    /** 什么规则都没有的。文件读不出来，或者安装包里根本不带（手机上的）时顶上 */
    static final CarFile NONE = blank();

    private static CarFile blank() {
        try { return read("{\"format\":1,\"id\":\"none\",\"name\":\"没有配置\"}"); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    public boolean none() { return this == NONE; }

    // ------------------------------------------------------------ 写回去

    /** 只写认得的项，不认得的不会跟着传下去 */
    public Map<String, Object> json() {
        Map<String, Object> o = Json.map("format", FORMAT, "id", id, "name", name, "short", brief, "rev", rev);
        if (!author.isEmpty()) o.put("author", author);
        if (!note.isEmpty()) o.put("note", note);
        o.put("models", models);
        o.put("builds", builds);
        o.put("link", Json.map("log", log, "bus", servers, "follow", follow, "first", first));
        o.put("car", Json.map("shown", Arrays.<Object>asList(shown[0], shown[1]), "steer", steer, "base", base, "tyre", Arrays.<Object>asList(tyre[0], tyre[1]), "top", top));
        List<Object> a = new ArrayList<Object>(), b = new ArrayList<Object>(), c = new ArrayList<Object>(), r = new ArrayList<Object>();
        for (Rule x : lines) a.add(x.json());
        for (Rule x : bus) b.add(x.json());
        for (Rule x : keys) c.add(x.json());
        for (int x : record) r.add("0x" + Integer.toHexString(x));
        o.put("lines", a);
        o.put("bus", b);
        o.put("keys", c);
        if (song != null) o.put("song", song.json());
        if (!r.isEmpty()) o.put("record", r);
        return o;
    }

    /** 只读总线上的几样时用的一份：want 都当成主要的，help 照原样留着，日志和适配服务的规则都不要。核对过的才要 */
    public CarFile only(Collection<What> want, Collection<What> help) {
        Map<String, Object> o = json();
        List<Object> l = new ArrayList<Object>();
        for (Rule r : bus) {
            if (r.guess || !want.contains(r.what) && !help.contains(r.what)) continue;
            Map<String, Object> m = new LinkedHashMap<String, Object>(r.json());
            if (want.contains(r.what)) m.remove("spare");
            l.add(m);
        }
        for (String k : LISTS) o.put(k, k.equals("bus") ? l : new ArrayList<Object>());
        o.remove("song");
        o.remove("record");
        try { return of(o); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    /** 这种车机用过 */
    public boolean fits(String model) { return models.contains(model); }

    /** 规则在这一版车机系统上核对过 */
    public boolean checked(String build) { return builds.contains(build); }

    /** 全部规则，日志的在前，然后是总线、适配服务，位置就是 {@link Rule#no} */
    public List<Rule> all() {
        List<Rule> l = new ArrayList<Rule>(lines);
        l.addAll(bus);
        l.addAll(keys);
        return l;
    }

    /** 认得哪些信号的名字；guess 是要看还没核对过的那些。核对过的不重复列进没核对过的 */
    public List<String> knows(boolean guess) {
        Set<String> sure = new LinkedHashSet<String>(), rest = new LinkedHashSet<String>();
        for (Rule r : all()) (r.guess ? rest : sure).add(r.what.name);
        rest.removeAll(sure);
        return new ArrayList<String>(guess ? rest : sure);
    }

    // ------------------------------------------------------------ 核对

    /** 车里的地址。193.18 是长城车机和车外系统之间用的 */
    static boolean inside(String ip) {
        String[] p = ip.split("\\.", -1);
        if (p.length != 4) return false;
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!p[i].matches("\\d{1,3}") || (n[i] = Integer.parseInt(p[i])) > 255) return false;
        }
        return n[0] == 10 || n[0] == 127 || n[0] == 172 && n[1] >= 16 && n[1] < 32 || n[0] == 192 && n[1] == 168 || n[0] == 193 && n[1] == 18;
    }

    private static String place(String s) throws IOException {
        int k = s.indexOf(':');
        if (k < 0 || !s.substring(k + 1).matches("[1-9]\\d{0,4}") || Integer.parseInt(s.substring(k + 1)) > 65535) throw new IOException("地址要写成 193.18.1.200:23 这样");
        if (!inside(s.substring(0, k))) throw new IOException(s + " 不是车里的地址");
        return s;
    }

    static String words(Map<String, Object> o, String k, int most) {
        String s = Json.str(o, k, "").replaceAll("\\p{Cntrl}+", " ").trim();
        return s.length() > most ? s.substring(0, most) : s;
    }

    private static List<String> list(Map<String, Object> o, String k, int most, String form, String call) throws IOException {
        List<String> l = new ArrayList<String>();
        for (Object x : Json.arr(o.get(k))) {
            String s = String.valueOf(x).trim();
            if (l.size() >= most || !s.matches(form)) throw new IOException(call + (l.size() >= most ? "太多了" : "的写法不对"));
            l.add(s);
        }
        return Collections.unmodifiableList(l);
    }

    private static double[] pair(Map<String, Object> o, String k, double lo, double hi, double lo2, double hi2, double def, double def2) throws IOException {
        List<Object> a = Json.arr(o.get(k));
        if (a.isEmpty()) return new double[]{def, def2};
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        if (a.size() != 2) throw new IOException(k + " 要写两个数");
        m.put(k, a.get(0));
        m.put(k + " 第二个", a.get(1));
        return new double[]{Rule.between(m, k, lo, hi, def), Rule.between(m, k + " 第二个", lo2, hi2, def2)};
    }
}
