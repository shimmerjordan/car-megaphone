package com.cockpitlab.core.theme;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 自定义区域轮播用的静态图片与短视频库。存在 garage/media 目录，手机与车机共用同一份清单与顺序。
 */
public final class MediaBox {
    /** 视频由系统播放器边读边放，不进内存，所以大一点没关系；存之前另外看剩余空间 */
    public static final long MAX_BYTES = 300L << 20;
    public static final int MAX_ITEMS = 24;
    /** 给车机留的空间 */
    private static final long SPARE = 500L << 20;
    public static final String KINDS = "图片收 jpg、png、webp、gif，视频收 mp4、mov、mkv、webm";
    private static final String PREF = "mediaOrder";

    private final File dir;
    private final Prefs prefs;

    public MediaBox(File dir, Prefs prefs) {
        this.dir = dir;
        this.prefs = prefs;
        dir.mkdirs();
    }

    public File dir() { return dir; }

    /** 这么大的文件收不收，不收就返回原因。大小还不知道时给 0 */
    public String full(String name, long size) {
        if (!okName(name)) return KINDS;
        if (size > MAX_BYTES) return "一个文件最多 " + (MAX_BYTES >> 20) + " MB";
        if (!new File(dir, name).isFile() && count() >= MAX_ITEMS) return "最多放 " + MAX_ITEMS + " 个，先删掉几个";
        return dir.getUsableSpace() < size + SPARE ? "存储空间不够了" : null;
    }

    public static boolean okName(String name) {
        if (name == null || name.isEmpty() || name.length() > 96) return false;
        if (name.startsWith(".") || name.contains("..")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || c == '/' || c == '\\' || c == '?' || c == '#' || c == '%' || c == '"' || c == '\''
                    || c == '<' || c == '>' || c == '*' || c == ':' || c == '|') return false;
        }
        String ext = extOf(name);
        return ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png") || ext.equals("webp")
                || ext.equals("gif") || isVideo(name);
    }

    public static String extOf(String name) {
        if (name == null) return "";
        int k = name.lastIndexOf('.');
        return k < 0 || k >= name.length() - 1 ? "" : name.substring(k + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean isVideo(String name) {
        String e = extOf(name);
        return e.equals("mp4") || e.equals("webm") || e.equals("m4v") || e.equals("mov") || e.equals("mkv");
    }

    public static String mimeOf(String name) {
        String e = extOf(name);
        if (e.equals("jpg") || e.equals("jpeg")) return "image/jpeg";
        if (e.equals("png")) return "image/png";
        if (e.equals("webp")) return "image/webp";
        if (e.equals("gif")) return "image/gif";
        if (e.equals("mp4") || e.equals("m4v")) return "video/mp4";
        if (e.equals("mov")) return "video/quicktime";
        if (e.equals("mkv")) return "video/x-matroska";
        if (e.equals("webm")) return "video/webm";
        return "application/octet-stream";
    }

    /** 把任意外部文件名清理成安全且不重名的媒体文件名 */
    public String uniqueName(String raw, String fallbackExt) {
        String ext = extOf(raw);
        if (!okName("a." + ext)) ext = fallbackExt == null || fallbackExt.isEmpty() ? "jpg" : fallbackExt.toLowerCase(Locale.ROOT);
        String stem = raw == null ? "" : raw;
        int slash = Math.max(stem.lastIndexOf('/'), stem.lastIndexOf('\\'));
        if (slash >= 0) stem = stem.substring(slash + 1);
        int dot = stem.lastIndexOf('.');
        if (dot > 0) stem = stem.substring(0, dot);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < stem.length() && b.length() < 36; i++) {
            char c = stem.charAt(i);
            if (c >= 32 && c != '/' && c != '\\' && c != '?' && c != '#' && c != '%' && c != '"' && c != '\''
                    && c != '<' && c != '>' && c != '*' && c != ':' && c != '|' && c != '.') b.append(c);
            else if (b.length() > 0 && b.charAt(b.length() - 1) != '_') b.append('_');
        }
        String base = b.toString().trim();
        if (base.isEmpty()) base = (isVideo("a." + ext) ? "clip_" : "pic_") + Long.toString(System.currentTimeMillis() % 1000000L, 36);
        String cand = base + "." + ext;
        for (int n = 2; new File(dir, cand).exists() && n < 200; n++) cand = base + "_" + n + "." + ext;
        return cand;
    }

    public int count() { return orderedFiles().size(); }

    private synchronized List<File> orderedFiles() {
        File[] raw = dir.listFiles();
        Map<String, File> map = new LinkedHashMap<String, File>();
        if (raw != null) {
            Arrays.sort(raw, new Comparator<File>() {
                @Override public int compare(File a, File b) {
                    int c = Long.compare(a.lastModified(), b.lastModified());
                    return c != 0 ? c : a.getName().compareTo(b.getName());
                }
            });
            for (int i = 0; i < raw.length; i++) {
                File f = raw[i];
                if (f.isFile() && f.length() > 0 && okName(f.getName())) map.put(f.getName(), f);
            }
        }
        List<File> out = new ArrayList<File>();
        for (Object o : Json.arr(prefs.raw(PREF))) {
            String n = String.valueOf(o);
            File f = map.remove(n);
            if (f != null && out.size() < MAX_ITEMS) out.add(f);
        }
        for (File f : map.values()) {
            if (out.size() >= MAX_ITEMS) break;
            out.add(f);
        }
        return out;
    }

    private synchronized void saveOrder(List<File> files) {
        List<Object> names = new ArrayList<Object>(files.size());
        for (int i = 0; i < files.size(); i++) names.add(files.get(i).getName());
        prefs.set(PREF, names);
    }

    /** 完整清单，给手机与中控管理页显示 */
    public List<Object> list() {
        List<File> fs = orderedFiles();
        List<Object> out = new ArrayList<Object>(fs.size());
        for (int i = 0; i < fs.size(); i++) {
            File f = fs.get(i);
            String n = f.getName();
            out.add(Json.map("name", n, "kind", isVideo(n) ? "vid" : "img", "size", f.length(), "at", f.lastModified()));
        }
        return out;
    }

    /** 名字里没有后缀时，按系统说的类型来。都认不出返回空的 */
    public static String extOf(String name, String mime) {
        String e = extOf(name);
        if (okName("a." + e)) return e;
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        String[] k = {"mp4", "mp4", "webm", "webm", "quicktime", "mov", "matroska", "mkv", "gif", "gif", "png", "png", "webp", "webp", "jp", "jpg"};
        for (int i = 0; i < k.length; i += 2) if (m.contains(k[i])) return k[i + 1];
        return "";
    }

    /** 精简清单，经 Live.settings 实时下发给仪表和 HUD 网页 */
    public List<Object> compact() {
        List<File> fs = orderedFiles();
        List<Object> out = new ArrayList<Object>(fs.size());
        for (int i = 0; i < fs.size(); i++) {
            File f = fs.get(i);
            String n = f.getName();
            out.add(Json.map("n", n, "k", isVideo(n) ? "v" : "i", "s", f.length()));
        }
        return out;
    }

    /** 调整轮播顺序：dir < 0 上移，dir > 0 下移 */
    public synchronized boolean move(String name, int dir) {
        if (!okName(name) || dir == 0) return false;
        List<File> fs = orderedFiles();
        int idx = -1;
        for (int i = 0; i < fs.size(); i++) if (fs.get(i).getName().equals(name)) { idx = i; break; }
        if (idx < 0) return false;
        int to = idx + (dir < 0 ? -1 : 1);
        if (to < 0 || to >= fs.size()) return false;
        File x = fs.remove(idx);
        fs.add(to, x);
        saveOrder(fs);
        return true;
    }

    /** 删除单项并同步清理顺序列表 */
    public synchronized boolean delete(String name) {
        if (!okName(name)) return false;
        File f = new File(dir, name);
        File part = new File(f.getPath() + ".part");
        boolean any = part.delete();
        if (f.exists()) any |= f.delete();
        saveOrder(orderedFiles());
        return any;
    }

    /** to 已经在文件夹里了，让它顶替 from，还排在原来的位置 */
    public synchronized void swap(String from, String to) {
        List<Object> names = new ArrayList<Object>();
        for (File f : orderedFiles()) if (!f.getName().equals(to)) names.add(f.getName().equals(from) ? to : f.getName());
        if (!names.contains(to) || !new File(dir, from).delete()) return;
        prefs.set(PREF, names);
    }

    public synchronized void syncOrder() { saveOrder(orderedFiles()); }
}
