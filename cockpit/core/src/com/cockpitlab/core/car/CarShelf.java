package com.cockpitlab.core.car;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * 手上有哪几份车型配置，正用着哪一份。自带的在安装包的 cars/ 里，收下的在应用目录的 cars/ 里。
 * 没选过的按车机型号挑，没有对得上的用坦克 400 的。
 */
public final class CarShelf {
    public static final String FIRST = "tank400-hi4t-2024", OTHER = "other";
    private static final String[] BUILT = {FIRST, OTHER};
    private static final int MOST = 30;
    /** 选了哪一份；问过是不是这款车，没答；哪几条规则车主看过，说对还是不对 */
    private static final String PICK = "spec", LATER = "specLater", SAID = "specSaid.";

    /** 安装包里的文件，没有的是 null；这是哪种车机 */
    public interface Box {
        byte[] open(String name);
        String model();
    }

    private final Platform pf;
    private final Prefs prefs;
    private final File dir;
    private final Box box;
    private volatile CarFile now;
    /** 出了什么事，要记进日志的一句话 */
    private volatile String note = "";
    /** 上次在 U 盘和下载目录里找到的，按编号取 */
    private final Map<String, File> found = new LinkedHashMap<String, File>();

    public CarShelf(final Platform pf, Prefs prefs) {
        this(pf, prefs, pf.dir(), new Box() {
            @Override public byte[] open(String name) { return pf.asset(name); }
            @Override public String model() { return pf.model(); }
        });
    }

    /** 座舱没在跑的时候，只来看看正用着哪一份（{@link #now}、{@link #picked}），别的都不能叫。home 是座舱的目录 */
    public CarShelf(File home, Box box) { this(null, new Prefs(new File(home, "settings.json")), home, box); }

    private CarShelf(Platform pf, Prefs prefs, File home, Box box) {
        this.pf = pf;
        this.prefs = prefs;
        this.box = box;
        dir = new File(home, "cars");
    }

    /** 正用着的这一份。读不出来就退回坦克 400 的，不能让软件打不开 */
    public synchronized CarFile now() {
        if (now != null) return now;
        if (box.open("cars/" + FIRST + ".json") == null) return now = CarFile.NONE;
        String id = prefs.str(PICK, "");
        if (id.isEmpty()) id = fit();
        try { return now = load(id); }
        catch (IOException e) { note = "车型配置 " + id + " 读不出来，先用坦克 400 的：" + e.getMessage(); }
        try { return now = load(FIRST); }
        catch (IOException e) { note = "自带的车型配置读不出来：" + e.getMessage(); }
        return now = CarFile.NONE;
    }

    /** 是车主自己选的，不是默认的 */
    public boolean picked() { return !prefs.str(PICK, "").isEmpty(); }

    /** 中控首页要知道的几样。手机的安装包里没有配置，是 null */
    public Map<String, Object> brief() {
        CarFile f = now();
        return f.none() ? null : Json.map("id", f.id, "name", f.name, "fits", f.fits(box.model()), "any", f.models.isEmpty(), "checked", f.checked(pf.build()), "picked", picked(), "asked", prefs.bool(LATER, false));
    }

    /** 说一次就清掉，没有就是空的 */
    public String note() { String s = note; note = ""; return s; }

    /** 自带的里面，车机型号对得上的那一份 */
    private String fit() {
        for (String id : BUILT) try { if (load(id).fits(box.model())) return id; } catch (IOException e) { note = id + " 读不出来：" + e.getMessage(); }
        return FIRST;
    }

    static boolean built(String id) { return Arrays.asList(BUILT).contains(id); }

    private File file(String id) throws IOException {
        if (!id.matches("[a-z0-9][a-z0-9-]{2,47}")) throw new IOException("没有这份配置");
        return new File(dir, id + ".json");
    }

    private String text(String id) throws IOException {
        if (!built(id)) return text(file(id));
        byte[] b = box.open("cars/" + id + ".json");
        if (b == null) throw new IOException("安装包里没有");
        return new String(b, "UTF-8");
    }

    private static String text(File f) throws IOException {
        if (!f.isFile()) throw new IOException("文件不在了，U 盘可能拔了");
        if (f.length() > CarFile.MOST) throw new IOException("文件太大，不是车型配置");
        return Prefs.read(f);
    }

    private CarFile load(String id) throws IOException {
        CarFile f = open(text(id));
        // 车主核对过的听车主的：说对的当成核对过的用，说不对的只在“车上读到的数据”里给人看
        Map<String, Object> said = said(id);
        if (said.isEmpty()) return f;
        Map<String, Object> o = f.json();
        int i = 0;
        List<Rule> all = f.all();
        for (String k : CarFile.LISTS) for (Object r : Json.arr(o.get(k))) {
            Object ok = said.get(all.get(i++).mark());
            if (ok != null) Json.obj(r).put("try", !Boolean.TRUE.equals(ok));
        }
        return CarFile.of(o);
    }

    /** 读懂一份。写着 like 的，规则照搬那一份自带的，都算没核对过 */
    private CarFile open(String s) throws IOException {
        Map<String, Object> o = CarFile.parse(s);
        String like = Json.str(o, "like", "");
        if (built(like)) {
            Map<String, Object> from = CarFile.parse(text(like));
            for (String k : CarFile.LISTS) {
                if (o.containsKey(k)) continue;
                List<Object> l = new ArrayList<Object>();
                for (Object r : Json.arr(from.get(k))) { Map<String, Object> m = new LinkedHashMap<String, Object>(Json.obj(r)); m.put("try", true); l.add(m); }
                o.put(k, l);
            }
            for (String k : new String[]{"link", "car", "record"}) if (!o.containsKey(k) && from.containsKey(k)) o.put(k, from.get(k));
        }
        return CarFile.of(o);
    }

    // ------------------------------------------------------------ 车主核对

    /** 规则的记号 → 对不对 */
    private Map<String, Object> said(String id) { return Json.obj(prefs.raw(SAID + id)); }

    /** 一条规则，车主对着仪表看过，说对还是不对。规则变了记号就变，要重新看 */
    public synchronized Rule say(String mark, boolean ok) throws IOException {
        String id = now().id;
        Map<String, Object> s = new LinkedHashMap<String, Object>();
        Rule hit = null;
        // 和文件里写的一样就不用记；文件里已经没有的规则也不留
        for (Rule r : open(text(id)).all()) {
            String k = r.mark();
            Object had = k.equals(mark) ? (Object) ok : said(id).get(k);
            if (k.equals(mark)) hit = r;
            if (had instanceof Boolean && (Boolean) had == r.guess) s.put(k, had);
        }
        if (hit == null) throw new IOException("没有这条规则");
        prefs.set(SAID + id, s.isEmpty() ? null : s);
        now = load(id);
        return hit;
    }

    /** 车主说过的，写进报告 */
    public List<Object> told() {
        List<Object> l = new ArrayList<Object>();
        CarFile f = now();
        Map<String, Object> s = said(f.id);
        for (Rule r : f.all()) if (s.get(r.mark()) != null) l.add(r.what.name + "，" + r.from() + (Boolean.TRUE.equals(s.get(r.mark())) ? "，对" : "，不对"));
        return l;
    }

    // ------------------------------------------------------------ 有哪些，换一份

    /** 全部，自带的在前。坏了的不列 */
    private List<CarFile> all() {
        List<String> ids = new ArrayList<String>(Arrays.asList(BUILT));
        String[] mine = dir.list();
        if (mine != null) {
            Arrays.sort(mine);
            for (String n : mine) if (n.endsWith(".json")) ids.add(n.substring(0, n.length() - 5));
        }
        List<CarFile> l = new ArrayList<CarFile>();
        for (String id : ids) try { l.add(load(id)); } catch (IOException e) { note = id + " 读不出来：" + e.getMessage(); }
        return l;
    }

    public Map<String, Object> list() {
        List<Object> a = new ArrayList<Object>();
        for (CarFile f : all()) a.add(card(f));
        CarFile f = now();
        return Json.map("now", f.id, "picked", picked(), "model", box.model(), "build", pf.build(), "fits", f.fits(box.model()), "checked", f.checked(pf.build()), "list", a);
    }

    /** 给人看的几项。文件是别人写的，页面上要当普通的字来放 */
    private Map<String, Object> card(CarFile f) {
        return Json.map("id", f.id, "name", f.name, "author", f.author, "note", f.note, "rev", f.rev, "built", built(f.id), "fits", f.fits(box.model()), "any", f.models.isEmpty(), "checked", f.checked(pf.build()),
                "knows", f.knows(false), "tries", f.knows(true), "said", said(f.id).size(), "log", f.log);
    }

    /** 换成这一份。用着它的那几处要重新开始，见 Cockpit.useCar */
    public synchronized void use(String id) throws IOException {
        now = load(id);
        prefs.set(PICK, id);
    }

    /** 默认的这一份，车主说先用着 */
    public synchronized void keep() { prefs.set(PICK, now().id); }

    /** 问是不是这款车，没答就关掉了：不再问，也不算选了 */
    public synchronized void later() { prefs.set(LATER, true); }

    /** 收下的才删得掉。正用着的先换别的 */
    public synchronized void drop(String id) throws IOException {
        if (built(id)) throw new IOException("自带的不能删");
        if (id.equals(now().id)) throw new IOException("正在用，先换成别的");
        file(id).delete();
        prefs.set(SAID + id, null);
    }

    // ------------------------------------------------------------ 收下一份

    /** 收下以前先看看里面是什么。have 是手上已经有一份同样编号的，收下会换掉它 */
    public Map<String, Object> look(String s) throws IOException {
        CarFile f = open(s);
        Map<String, Object> m = card(f);
        m.put("built", false);
        m.put("said", 0);
        m.put("have", !built(f.id) && file(f.id).isFile());
        return m;
    }

    /** 收下一份，返回存成了哪个编号：和自带的重了要改一个。只存认得的项 */
    public synchronized String add(String s) throws IOException {
        CarFile f = open(s);
        Map<String, Object> o = f.json();
        String id = f.id;
        if (built(id)) o.put("id", id = tail(id, Json.write(o)));
        File to = file(id);
        String[] had = dir.list();
        if (!to.exists() && had != null && had.length >= MOST) throw new IOException("最多放 " + MOST + " 份，先删几份");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("存不进去，看看存储空间");
        Prefs.writeAtomic(to, Json.pretty(o).getBytes("UTF-8"));
        // 内容换了，以前说对的不算数
        prefs.set(SAID + id, null);
        return id;
    }

    /** U 盘、车机下载目录、手机传来的文件里，像车型配置的 */
    public synchronized List<Object> find() {
        found.clear();
        List<File> in = new ArrayList<File>();
        if (pf.inbox() != null) in.add(pf.inbox());
        if (pf.shared() != null) in.add(pf.shared());
        for (Platform.Disk d : pf.disks()) { in.add(d.dir); in.add(new File(d.dir, "Download")); }
        List<Object> l = new ArrayList<Object>();
        Set<String> seen = new LinkedHashSet<String>();
        for (File d : in) {
            File[] all = d.listFiles();
            for (int i = 0; all != null && i < all.length && l.size() < 20; i++) {
                File f = all[i];
                if (!f.getName().toLowerCase(Locale.US).endsWith(".json") || f.length() > CarFile.MOST || !seen.add(f.getAbsolutePath())) continue;
                try {
                    Map<String, Object> m = look(text(f));
                    String k = Integer.toString(found.size());
                    found.put(k, f);
                    m.put("at", k);
                    m.put("file", f.getName());
                    l.add(m);
                } catch (IOException e) { continue; }
            }
        }
        return l;
    }

    /** 收下 {@link #find} 找到的第几个 */
    public String take(String at) throws IOException {
        File f;
        synchronized (this) { f = found.get(at); }
        if (f == null) throw new IOException("文件不在了，再找一次");
        return add(text(f));
    }

    // ------------------------------------------------------------ 网上的

    private static final String REPO = "cockpit/cars/";

    /** 仓库 cockpit/cars/ 里的。要上网，不能在界面线程上 */
    public List<Object> online() throws IOException {
        List<Object> l = new ArrayList<Object>();
        List<CarFile> mine = all();
        for (Object o : CarFile.list(pf.repo(REPO + "index.json"))) {
            Map<String, Object> m = Json.obj(o);
            String id = Json.str(m, "id", "");
            if (l.size() >= 100 || !id.matches("[a-z0-9][a-z0-9-]{2,47}") || id.equals(OTHER)) continue;
            int rev = (int) Json.num(m, "rev", 0), had = 0;
            for (CarFile f : mine) if (f.id.equals(id) || f.id.startsWith(id + "-")) had = Math.max(had, f.rev);
            l.add(Json.map("id", id, "name", CarFile.words(m, "name", 40), "author", CarFile.words(m, "author", 30), "note", CarFile.words(m, "note", 300), "rev", rev,
                    "fits", Json.arr(m.get("models")).contains(box.model()), "had", had));
        }
        return l;
    }

    /** 从网上收下一份 */
    public String fetch(String id) throws IOException {
        if (!id.matches("[a-z0-9][a-z0-9-]{2,47}")) throw new IOException("没有这份配置");
        return add(pf.repo(REPO + id + ".json"));
    }

    // ------------------------------------------------------------ 分享

    /** 正用着的这一份写成文件，连同车主核对过的。放在车机下载目录里，返回文件名 */
    public String share(String name) throws IOException {
        CarFile f = now();
        name = name.replaceAll("\\p{Cntrl}+", " ").trim();
        if (name.isEmpty()) throw new IOException("写上车型和年款");
        if (pf.shared() == null) throw new IOException("没有存储权限，存不了文件");
        Map<String, Object> o = f.json();
        o.put("name", name.length() > 40 ? name.substring(0, 40) : name);
        o.remove("short");
        String id = f.id.replaceFirst("(-[0-9a-f]{4})+$", "");
        o.put("id", tail(id, name + pf.installId()));
        o.put("rev", Integer.parseInt(new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date(pf.wall()))));
        List<Object> models = new ArrayList<Object>(f.models);
        if (!box.model().isEmpty() && !models.contains(box.model())) models.add(box.model());
        o.put("models", models);
        // 自己读一遍，读不懂的不能给别人
        String s = Json.pretty(CarFile.of(o).json());
        File to = new File(pf.shared(), "车型-" + Json.str(o, "id", "") + ".json");
        Prefs.writeAtomic(to, s.getBytes("UTF-8"));
        return to.getName();
    }

    /** 编号后面加四个字，和别的区分开 */
    private static String tail(String id, String of) throws IOException {
        CRC32 c = new CRC32();
        c.update(of.getBytes("UTF-8"));
        return (id.length() > 42 ? id.substring(0, 42) : id) + "-" + String.format(Locale.US, "%04x", c.getValue() & 0xffff);
    }
}
