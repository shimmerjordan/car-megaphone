package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer.Halt;
import com.cockpitlab.core.theme.MediaBox;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 车主自己的东西：导入的车模、自选的底图、车衣，和挑图片时看的小图。都存在应用自己的文件夹里。 */
public final class Garage {
    /** 一个车模连模板最多这么大 */
    private static final long MAX = 60L << 20;
    /** 车衣的图片先缩到 2048 以内才送来，用不了这么大 */
    static final long WRAP_MAX = 12L << 20;

    /** 打开一张图片，缩到放得进 w×h，编成 JPEG。安卓和电脑各做各的 */
    public interface Small { byte[] jpeg(File f, int w, int h) throws IOException; }

    private final Cockpit c;
    private final Small small;

    public Garage(Cockpit c) { this(c, null); }

    public Garage(Cockpit c, Small small) {
        this.c = c;
        this.small = small;
    }

    public static File dir(Cockpit c) { return new File(c.pf.dir(), "garage"); }

    private static File car(File dir, String id) throws Halt {
        if (!id.matches("[a-z0-9-]{1,32}")) throw new Halt(400, "车模名只能用小写字母、数字、横线");
        return new File(new File(dir, "cars"), id);
    }

    /** 不认识的动作返回 null */
    public Object act(String act, Map<String, Object> m) throws Exception {
        File dir = dir(c);
        if (act.equals("cars")) return cars(dir);
        // 能挑来当背景、车衣、轮播的图片和视频
        if (act.equals("pickable")) return Json.map("files", pickable(Json.bool(m, "video", false)));
        // 看一眼：挑图片时的小图，“文件”里点开的一张。网页在鸣野那边，直接读不到车机里的文件
        if (act.equals("peek") && small != null) {
            String root = Json.str(m, "root", "");
            File f = root.isEmpty() ? pick(m, false) : c.files.picture(root, Json.str(m, "path", ""));
            int w = (int) Math.max(120, Math.min(1920, Json.num(m, "w", 480)));
            return Json.map("data", "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(small.jpeg(f, w, w * 5 / 8)));
        }
        if (act.equals("save")) {
            String kind = Json.str(m, "kind", "");
            File f;
            if (kind.equals("photo")) f = new File(dir, "photo");
            else if (kind.equals("wrap")) return save(new File(dir, "wrap"), m, WRAP_MAX);
            else if (kind.equals("media")) {
                String name = Json.str(m, "name", "");
                String no = c.media.full(name, Json.num(m, "at", 0) > 0 ? 0 : (long) Json.num(m, "total", 0));
                if (no != null) throw new Halt(400, no);
                f = new File(c.media.dir(), name);
                Map<String, Object> r = save(f, m, MediaBox.MAX_BYTES);
                if (Json.bool(m, "last", false)) {
                    c.onUi(new java.util.concurrent.Callable<Object>() {
                        @Override public Object call() { c.touchMedia(); return null; }
                    });
                    r.put("name", name);
                    r.put("media", c.media.list());
                }
                return r;
            }
            else if (kind.equals("model") || kind.equals("template")) f = new File(car(dir, Json.str(m, "id", "")), kind.equals("model") ? "model.bin" : "template.json");
            else throw new Halt(400, "不收这种文件");
            return save(f, m, MAX);
        }
        if (act.equals("carFiles")) return Json.map("files", files());
        if (act.equals("takeCar")) return take(dir, Json.str(m, "path", ""));
        if (act.equals("dropCar")) {
            File f = car(dir, Json.str(m, "id", ""));
            for (String n : new String[]{"model.bin", "template.json", "model.bin.part", "template.json.part"}) new File(f, n).delete();
            f.delete();
            if (("my." + f.getName()).equals(c.web().get("car"))) c.web(Json.map("car", "tank400"));
            return cars(dir);
        }
        return null;
    }

    /** 页面挑中的那一个。只认刚才列出来的 */
    public File pick(Map<String, Object> m, boolean video) throws Halt {
        String f = Json.str(m, "path", "");
        for (Object o : pickable(video)) if (f.equals(Json.str(Json.obj(o), "path", ""))) return new File(f);
        throw new Halt(404, "没有这个文件");
    }

    /** Download、收件箱，和插着的 U 盘最外面一层 */
    private List<Object> pickable(boolean video) {
        List<File> at = new ArrayList<File>();
        at.add(c.pf.shared());
        at.add(c.pf.inbox());
        for (Platform.Disk d : c.pf.disks()) if (!d.id.equals("disk")) at.add(d.dir);
        List<Object> l = new ArrayList<Object>();
        for (File d : at) {
            File[] f = d == null ? null : d.listFiles();
            if (f == null) continue;
            Arrays.sort(f);
            for (File x : f) {
                String n = x.getName().toLowerCase(Locale.ROOT);
                boolean pic = n.matches(".*\\.(jpe?g|png|webp)");
                if (x.isFile() && x.length() > 0 && !n.startsWith(".") && (pic || video && MediaBox.okName(x.getName())))
                    l.add(Json.map("name", x.getName(), "path", x.getPath(), "size", x.length(), "pic", pic, "big", x.length() > MediaBox.MAX_BYTES));
            }
        }
        return l;
    }

    /** 手机送来的车衣图片，手机上已经缩好了。认得出是图片才换上 */
    static void wrap(final Cockpit c, byte[] b) throws Exception {
        boolean jpg = b.length > 3 && b[0] == (byte) 0xff && b[1] == (byte) 0xd8, png = b.length > 8 && b[0] == (byte) 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G', webp = b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[8] == 'W' && b[9] == 'E';
        if (!jpg && !png && !webp) throw new Halt(400, "这不是图片");
        File f = new File(dir(c), "wrap"), part = new File(f.getPath() + ".part");
        if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) throw new IOException("建不了文件夹");
        FileOutputStream o = new FileOutputStream(part);
        try { o.write(b); o.getFD().sync(); } finally { o.close(); }
        if (f.exists() && !f.delete() || !part.renameTo(f)) throw new IOException("图片存不进去");
        c.onUi(new java.util.concurrent.Callable<Object>() {
            @Override public Object call() { return c.web(Json.map("wrap", Long.toString(c.pf.wall()))); }
        });
    }

    private static Object cars(File dir) {
        List<Object> l = new ArrayList<Object>();
        File[] a = new File(dir, "cars").listFiles();
        if (a != null) {
            Arrays.sort(a);
            for (File f : a) {
                File b = new File(f, "model.bin");
                if (!b.isFile()) continue;
                Map<String, Object> t = Json.obj(head(b).get("template"));
                l.add(Json.map("id", f.getName(), "size", b.length(), "name", Json.str(t, "name", f.getName()), "credit", Json.str(t, "credit", ""), "link", Json.str(t, "link", "")));
            }
        }
        return Json.map("cars", l);
    }

    /** 车型文件的开头：“CAR2”、四个字节的长度、一段 JSON。不对的返回空表 */
    static Map<String, Object> head(File f) {
        try {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            try {
                byte[] b = new byte[8];
                r.readFully(b);
                int n = b[4] & 255 | (b[5] & 255) << 8 | (b[6] & 255) << 16 | (b[7] & 255) << 24;
                if (b[0] != 'C' || b[1] != 'A' || b[2] != 'R' || b[3] != '2' || n < 2 || n > 1 << 20 || n > r.length() - 8) return Json.map();
                byte[] j = new byte[n];
                r.readFully(j);
                return Json.parseObj(new String(j, "UTF-8"));
            } finally { r.close(); }
        } catch (IOException e) { return Json.map(); } catch (Json.ParseError e) { return Json.map(); }
    }

    /** 车主放进来的车型文件：收件箱和 Download 里的 .car */
    private List<Object> files() {
        List<Object> l = new ArrayList<Object>();
        for (File d : new File[]{c.pf.inbox(), c.pf.shared()}) {
            File[] a = d == null ? null : d.listFiles();
            if (a == null) continue;
            Arrays.sort(a);
            for (File f : a) if (f.isFile() && f.getName().endsWith(".car") && f.length() <= MAX) l.add(Json.map("name", f.getName().substring(0, f.getName().length() - 4), "path", f.getPath(), "size", f.length()));
        }
        return l;
    }

    private Object take(File dir, String path) throws Exception {
        File from = null;
        // 只收刚才列出来的
        for (Object o : files()) if (path.equals(Json.str(Json.obj(o), "path", ""))) from = new File(path);
        if (from == null) throw new Halt(404, "没有这个文件");
        Map<String, Object> h = head(from);
        if (Json.arr(h.get("mesh")).isEmpty()) throw new Halt(400, "这不是车型文件");
        String id = Json.str(Json.obj(h.get("template")), "id", "").toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9-]", "");
        if (id.isEmpty()) id = "car" + Long.toString(from.length(), 36);
        File to = car(dir, id), part = new File(to, "model.bin.part"), f = new File(to, "model.bin");
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("建不了文件夹");
        java.io.InputStream in = new java.io.FileInputStream(from);
        try {
            FileOutputStream o = new FileOutputStream(part);
            try {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                o.getFD().sync();
            } finally { o.close(); }
        } finally { in.close(); }
        if (f.exists() && !f.delete() || !part.renameTo(f)) throw new IOException("存不进去");
        c.box.step("车型", "导入 " + from.getName());
        return cars(dir);
    }

    /** 一块一块收：at 是从哪个字节开始，last 表示最后一块，收齐了才改成正式的名字 */
    private static Map<String, Object> save(File f, Map<String, Object> m, long limit) throws Exception {
        byte[] b = base64(Json.str(m, "data", ""));
        long at = (long) Json.num(m, "at", 0);
        if (at < 0 || at + b.length > limit) throw new Halt(413, "文件太大，最多 " + (limit >> 20) + " MB");
        File dir = f.getParentFile(), part = new File(f.getPath() + ".part");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("建不了文件夹");
        if (at == 0) new FileOutputStream(part).close();
        else if (part.length() != at) throw new Halt(409, "中间断过，重新来一次");
        RandomAccessFile o = new RandomAccessFile(part, "rw");
        try {
            o.seek(at);
            o.write(b);
            if (Json.bool(m, "last", false)) o.getFD().sync();
        } finally { o.close(); }
        if (Json.bool(m, "last", false)) {
            if (f.exists() && !f.delete()) throw new IOException("旧文件删不掉");
            if (!part.renameTo(f)) throw new IOException("改名失败");
        }
        return Json.map("ok", true, "size", at + b.length);
    }

    /** 安卓 8 才有 java.util.Base64，这里自己解，几行就够 */
    static byte[] base64(String s) throws Halt {
        int n = s.length();
        while (n > 0 && s.charAt(n - 1) == '=') n--;
        byte[] o = new byte[n * 3 / 4];
        int k = 0, acc = 0, bits = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            int v = c >= 'A' && c <= 'Z' ? c - 'A' : c >= 'a' && c <= 'z' ? c - 71 : c >= '0' && c <= '9' ? c + 4 : c == '+' ? 62 : c == '/' ? 63 : -1;
            if (v < 0) throw new Halt(400, "内容不对");
            acc = acc << 6 | v;
            bits += 6;
            if (bits >= 8) { bits -= 8; o[k++] = (byte) (acc >> bits); }
        }
        return o;
    }
}
