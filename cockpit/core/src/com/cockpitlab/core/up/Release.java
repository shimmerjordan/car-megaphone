package com.cockpitlab.core.up;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 发布页上的一版里，给某个应用用的那个安装包。 */
public final class Release {
    /** 版本，如 0.4.0；更新说明，已经去掉排版符号；文件名；SHA-256，不知道就是空的 */
    public final String version, notes, name, sha;
    /** 文件大小，不知道就是 0 */
    public final long size;
    /** 去哪里下载，前面的先试 */
    public final List<String> urls;

    public Release(String version, String notes, String name, long size, String sha, List<String> urls) {
        this.version = version;
        this.notes = notes;
        this.name = name;
        this.size = size;
        this.sha = sha;
        this.urls = urls;
    }

    /** 安装包叫什么。app 是 car 或 phone */
    public static String file(String app, String version) { return "cockpit-" + app + "-" + version + ".apk"; }

    private static String clean(String v) {
        String s = v.startsWith("v") ? v.substring(1) : v;
        return s.matches("\\d{1,6}(\\.\\d{1,6}){1,3}") ? s : null;
    }

    /** GitHub 接口的回答。里面没有这个应用的安装包就返回 null。cdn 是国内镜像上这个仓库的地址 */
    static Release api(Map<String, Object> m, String app, String web, String cdn) {
        String v = clean(Json.str(m, "tag_name", ""));
        if (v == null) return null;
        String want = file(app, v);
        for (Object o : Json.arr(m.get("assets"))) {
            Map<String, Object> a = Json.obj(o);
            if (!want.equals(Json.str(a, "name", ""))) continue;
            List<String> u = new ArrayList<String>();
            // 国内镜像快，先试它。车机上 github.com 常常打不开，接口那个地址能用，所以它排最后
            u.add(page(cdn, v, want));
            String api = Json.str(a, "url", ""), d = Json.str(a, "digest", "");
            if (!api.isEmpty()) u.add(api);
            u.add(page(web, v, want));
            return new Release(v, plain(Json.str(m, "body", "")), want, (long) Json.num(a, "size", 0), d.startsWith("sha256:") ? d.substring(7) : "", u);
        }
        return null;
    }

    /** 和安装包放在一起的 update.json。接口不让查的时候看它，镜像上也是它 */
    static Release side(Map<String, Object> m, String app, String web, String cdn) {
        String v = clean(Json.str(m, "version", ""));
        Map<String, Object> a = Json.obj(m.get(app));
        if (v == null || !file(app, v).equals(Json.str(a, "name", ""))) return null;
        List<String> u = new ArrayList<String>();
        u.add(page(cdn, v, file(app, v)));
        u.add(page(web, v, file(app, v)));
        return new Release(v, plain(Json.str(m, "notes", "")), file(app, v), (long) Json.num(a, "size", 0), Json.str(a, "sha256", ""), u);
    }

    private static String page(String web, String v, String name) { return web + "/releases/download/v" + v + "/" + name; }

    /** a 比 b 新 */
    public static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = part(x, i) - part(y, i);
            if (d != 0) return d > 0;
        }
        return false;
    }

    private static int part(String[] s, int i) {
        try { return i < s.length ? Integer.parseInt(s[i]) : 0; } catch (NumberFormatException e) { return 0; }
    }

    /** 更新说明是 Markdown 写的，去掉排版符号。发布页上教人下载哪个文件的那一段，在应用里用不上 */
    static String plain(String s) {
        StringBuilder b = new StringBuilder();
        for (String l : s.replace("\r", "").split("\n")) {
            if (l.startsWith("**怎么用")) break;
            l = l.replaceAll("!?\\[([^\\]]*)\\]\\([^)]*\\)", "$1").replaceAll("^#+\\s*", "").replaceAll("^(\\s*)[-*] ", "$1· ").replace("**", "").replace("`", "");
            if (l.trim().isEmpty() && (b.length() == 0 || b.charAt(b.length() - 1) == '\n' && b.length() > 1 && b.charAt(b.length() - 2) == '\n')) continue;
            b.append(l).append('\n');
        }
        String t = b.toString().trim();
        return t.length() > 1500 ? t.substring(0, 1500) + "…" : t;
    }
}
