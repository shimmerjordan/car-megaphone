package com.cockpitlab.core.net;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer.Halt;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 手机能碰到的文件夹。每个路径都核对真实位置，出不了这几个目录。 */
public final class FileBox {
    private static final long KEEP_FREE = 100L * 1024 * 1024;
    private static final int MOST = 3000;
    /** 整个存储里，系统自己建的文件夹。里面的东西能动，它们自己不能删、不能改名 */
    private static final Set<String> SYSTEM = new HashSet<String>(Arrays.asList("android", "alarms", "dcim", "documents", "download", "movies", "music", "notifications", "pictures", "podcasts", "ringtones"));
    /** 在手机和中控上排列的先后。U 盘跟在车机存储后面 */
    private static final List<String> ORDER = Arrays.asList("inbox", "shared", "disk", "usb", "media", "themes", "images", "captures", "logs");

    private static final class Root {
        final String label;
        final File dir;
        /** disk 是整个存储，不是应用自己的一个文件夹 */
        final boolean writable, disk;
        Root(String label, File dir, boolean writable, boolean disk) { this.label = label; this.dir = dir; this.writable = writable; this.disk = disk; }
    }

    private final Map<String, Root> roots = new ConcurrentHashMap<String, Root>();
    /** 有人要的地方没登记、或者登记过却不在了，先做这件事：也许应用刚启动还没认过 U 盘，也许刚插上、刚拔掉 */
    public volatile Runnable look;

    public void root(String id, String label, File dir, boolean writable) {
        if (dir == null) { roots.remove(id); return; }
        dir.mkdirs();
        roots.put(id, new Root(label, dir, writable, false));
    }

    /** 整个车机存储和插着的 U 盘。拔掉的去掉 */
    public void disks(List<Platform.Disk> l) {
        Set<String> now = new HashSet<String>();
        for (Platform.Disk d : l) { now.add(d.id); roots.put(d.id, new Root(d.label, d.dir, d.writable, true)); }
        for (Map.Entry<String, Root> e : roots.entrySet()) if (e.getValue().disk && !now.contains(e.getKey())) roots.remove(e.getKey());
    }

    private static int order(String id) {
        int i = ORDER.indexOf(id.startsWith("usb") ? "usb" : id);
        return i < 0 ? ORDER.size() : i;
    }

    public List<Object> roots() {
        List<String> ids = new ArrayList<String>(roots.keySet());
        java.util.Collections.sort(ids, new Comparator<String>() {
            @Override public int compare(String a, String b) { int k = order(a) - order(b); return k != 0 ? k : a.compareTo(b); }
        });
        List<Object> a = new ArrayList<Object>();
        for (String id : ids) {
            Root r = roots.get(id);
            if (r != null) a.add(Json.map("id", id, "name", r.label, "write", r.writable, "free", r.dir.getUsableSpace(), "all", r.dir.getTotalSpace()));
        }
        return a;
    }

    public String label(String root) { Root r = roots.get(root); return r == null ? root : r.label; }

    private static String[] segments(String path) {
        List<String> l = new ArrayList<String>();
        for (String s : (path == null ? "" : path).split("/")) if (!s.isEmpty()) l.add(s);
        return l.toArray(new String[0]);
    }

    /** 这一项能不能删、改名、挪走。不能就抛出原因 */
    File movable(String root, String path) throws Halt, IOException {
        File f = resolve(root, path, true);
        String[] s = segments(path);
        if (roots.get(root).disk && s.length == 1 && SYSTEM.contains(s[0].toLowerCase(Locale.ROOT))) throw new Halt(403, "“" + s[0] + "”是系统的文件夹，不能动，里面的可以");
        return f;
    }

    public File resolve(String root, String path, boolean write) throws Halt, IOException {
        Root r = roots.get(root);
        Runnable k = look;
        if (k != null && (r == null || r.disk && !r.dir.isDirectory())) { k.run(); r = roots.get(root); }
        if (r == null) throw new Halt(404, root.startsWith("usb") ? "U 盘已经拔掉了" : "没有这个文件夹：" + root);
        if (write && !r.writable) throw new Halt(403, r.label + "是只读的");
        if (write && r.disk) {
            String[] s = segments(path);
            if (s.length > 0 && s[0].equalsIgnoreCase("Android")) throw new Halt(403, "Android 文件夹是系统和各个应用用的，只能看");
        }
        String p = path == null ? "" : path;
        for (int i = 0; i < p.length(); i++) if (p.charAt(i) < 32 || p.charAt(i) == '\\') throw new Halt(400, "文件名里有不能用的字符");
        for (String seg : p.split("/")) {
            if (seg.equals("..") || seg.equals(".")) throw new Halt(400, "路径不对");
        }
        File base = r.dir.getCanonicalFile(), f = new File(base, p).getCanonicalFile();
        // 用真实路径再比一次，防止符号链接指到外面
        if (!f.equals(base) && !f.getPath().startsWith(base.getPath() + File.separator)) throw new Halt(403, "超出了允许的文件夹");
        if (write && f.equals(base)) throw new Halt(400, "缺少文件名");
        // 只管新起的名字，已经有的要能删、能改
        if (f.getName().getBytes("UTF-8").length > 200 && !f.exists()) throw new Halt(400, "文件名太长");
        return f;
    }

    public List<Object> list(String root, String path) throws Halt, IOException {
        File d = resolve(root, path, false);
        File[] f = d.listFiles();
        if (f == null) throw new Halt(404, "文件夹打不开");
        Arrays.sort(f, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        List<Object> a = new ArrayList<Object>();
        for (File x : f) {
            if (a.size() >= MOST) break;
            // 主题目录里的图片文件夹另有入口，不重复列
            if (x.isDirectory() && root.equals("themes")) continue;
            a.add(Json.map("name", x.getName(), "dir", x.isDirectory(), "size", x.isDirectory() ? 0 : x.length(), "at", x.lastModified()));
        }
        return a;
    }

    /** 能在页面上直接看的图片。太大的不给，免得把内存占满 */
    public File picture(String root, String path) throws Halt, IOException {
        File f = resolve(root, path, false);
        if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).matches(".*\\.(jpe?g|png|webp|gif|bmp)") || f.length() > 40000000) throw new Halt(404, "这个看不了");
        return f;
    }

    static File part(File f) { return new File(f.getPath() + ".part"); }

    public Map<String, Object> stat(String root, String path) throws Halt, IOException {
        File f = resolve(root, path, false), p = part(f);
        return Json.map("exists", f.isFile(), "size", f.isFile() ? f.length() : 0, "part", p.isFile() ? p.length() : 0);
    }

    /** 能不能收这个文件。手机先问这个再发内容，免得传了半天才被拒 */
    public File check(String root, String path, long need) throws Halt, IOException {
        File f = resolve(root, path, true);
        if (f.isDirectory()) throw new Halt(409, "已有同名文件夹");
        room(root, need);
        return f;
    }

    void room(String root, long need) throws Halt {
        // 子目录可能还没建，那时它的剩余空间读出来是 0，所以看根目录
        Root r = roots.get(root);
        if (r == null || r.dir.getUsableSpace() < need + KEEP_FREE) throw new Halt(507, root.startsWith("usb") ? "U 盘空间不够" : "车机存储不够");
    }

    /** 续传写入。返回 done=true 表示整个文件收完、校验通过、已改成正式文件名 */
    public Map<String, Object> put(String root, String path, long offset, long total, String sha, boolean replace,
                                   InputStream in, long len) throws Halt, IOException {
        if (total < 0 || offset < 0 || offset + len > total) throw new Halt(400, "大小对不上");
        final File f = check(root, path, total - offset), p = part(f);
        if (f.exists() && !replace) throw new Halt(409, "已有同名文件", Json.map("exists", true));
        long have = p.isFile() ? p.length() : 0;
        if (offset == 0 && have > 0) { if (!p.delete()) throw new Halt(500, "清不掉旧的半截文件"); have = 0; }
        if (have != offset) throw new Halt(409, "续传位置不对", Json.map("have", have));
        f.getParentFile().mkdirs();
        FileOutputStream o = new FileOutputStream(p, true);
        try {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            o.getFD().sync();
        } finally { o.close(); }
        long now = p.length();
        if (now < total) return Json.map("done", false, "have", now);
        if (sha != null && !sha.isEmpty() && !sha.equalsIgnoreCase(sha256(p))) {
            p.delete();
            throw new Halt(409, "校验不一致，文件在传输中损坏，请重传", Json.map("have", 0, "corrupt", true));
        }
        if (f.exists() && !f.delete()) throw new Halt(500, "替换不了旧文件");
        if (!p.renameTo(f)) throw new Halt(500, "改不了文件名");
        return Json.map("done", true, "size", total);
    }

    public void delete(String root, String path) throws Halt, IOException {
        File f = movable(root, path);
        if (f.isDirectory()) throw new Halt(400, "只能删单个文件");
        boolean any = part(f).delete();
        if (f.exists()) { if (!f.delete()) throw new Halt(500, "删不掉"); any = true; }
        if (!any) throw new Halt(404, "没有这个文件");
    }

    public void send(File f, HttpServer.Req q, HttpServer.Res r) throws IOException, Halt {
        if (!f.isFile()) throw new Halt(404, "没有这个文件");
        long size = f.length(), from = 0;
        String range = q.head.get("range");
        if (range != null && range.matches("bytes=\\d+-")) {
            from = Long.parseLong(range.substring(6, range.length() - 1));
            if (from >= size) throw new Halt(416, "已经到文件末尾");
        }
        RandomAccessFile a = new RandomAccessFile(f, "r");
        try {
            a.seek(from);
            r.head(from > 0 ? 206 : 200, "application/octet-stream", size - from,
                    from > 0 ? "Content-Range: bytes " + from + "-" + (size - 1) + "/" + size + "\r\n" : null);
            byte[] buf = new byte[65536];
            long left = size - from;
            while (left > 0) {
                int n = a.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new IOException("文件在发送时变短了");
                r.raw().write(buf, 0, n);
                left -= n;
            }
        } finally { a.close(); }
    }

    public static String sha256(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try { return sha256(in); } finally { in.close(); }
    }

    public static String sha256(InputStream in) throws IOException {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) d.update(buf, 0, n);
            return Pairing.hex(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }
}
