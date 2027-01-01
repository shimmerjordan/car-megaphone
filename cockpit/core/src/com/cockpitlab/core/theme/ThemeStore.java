package com.cockpitlab.core.theme;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 主题库。内置主题只读，改动会另存成“我的”主题。 */
public final class ThemeStore {
    private final File dir;
    private final List<Theme> all = new ArrayList<Theme>();
    private final List<String> broken = new ArrayList<String>();

    public ThemeStore(File dir) {
        this.dir = dir;
        dir.mkdirs();
        images().mkdirs();
        reload();
    }

    public File images() { return new File(dir, "img"); }

    public static boolean okId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,40}"); }

    /** 图片文件名：不许带路径 */
    public static boolean okImage(String n) {
        return n != null && n.length() <= 80 && n.indexOf('/') < 0 && n.indexOf('\\') < 0 && !n.startsWith(".")
                && n.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(png|jpg|jpeg)");
    }

    public synchronized void reload() {
        all.clear();
        broken.clear();
        all.addAll(Themes.builtin());
        File[] f = dir.listFiles();
        if (f == null) return;
        Arrays.sort(f);
        for (File x : f) {
            String n = x.getName();
            if (!n.endsWith(".json") || !okId(n.substring(0, n.length() - 5))) continue;
            try {
                if (x.length() > Theme.MAX_BYTES * 2L) throw new Json.ParseError("文件太大");
                Theme t = Theme.fromJson(n.substring(0, n.length() - 5), Prefs.read(x));
                if (find(t.id) == null) all.add(t);
            } catch (Exception e) { broken.add(n + "：" + e.getMessage()); }
        }
    }

    public synchronized List<Theme> all() { return new ArrayList<Theme>(all); }
    /** 读不出来的主题文件和原因 */
    public synchronized List<String> broken() { return new ArrayList<String>(broken); }

    public synchronized Theme find(String id) {
        for (Theme t : all) if (t.id.equals(id)) return t;
        return null;
    }

    public synchronized Theme orDefault(String id) {
        Theme t = find(id);
        return t == null ? all.get(0) : t;
    }

    public synchronized void save(Theme t) throws IOException {
        if (!okId(t.id)) throw new IOException("主题编号只能用字母、数字、横线");
        Theme old = find(t.id);
        if (old != null && old.builtin) throw new IOException("内置主题不能覆盖");
        Prefs.writeAtomic(new File(dir, t.id + ".json"), t.toJson().getBytes("UTF-8"));
        if (old == null) all.add(t); else all.set(all.indexOf(old), t);
    }

    public synchronized boolean delete(String id) {
        Theme t = find(id);
        if (t == null || t.builtin) return false;
        all.remove(t);
        return new File(dir, id + ".json").delete();
    }

    /** 从内置或已有主题复制一份可编辑的 */
    public synchronized Theme fork(Theme from, long wall) {
        String name = from.name.startsWith("我的") ? from.name : "我的" + from.name;
        String base = "my-" + Long.toString(wall / 1000, 36), id = base;
        for (int i = 2; find(id) != null; i++) id = base + "-" + i;
        String n = name;
        for (int i = 2; named(n); i++) n = name + " " + i;
        return from.copy(id, n);
    }

    private boolean named(String n) {
        for (Theme t : all) if (t.name.equals(n)) return true;
        return false;
    }
}
