package com.car.talk;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 手机要取、要存的整个车机存储、U 盘里的文件。在哪、叫什么由座舱核对（core 的 PhoneSide.find），这里照它说的开，不自己拼路径。
 * 不用安卓的东西，电脑上能测。
 */
final class PhoneDisk {
    private PhoneDisk() { }

    /** 来要的这台手机，是不是正连着车机的那一台 */
    interface Whose { boolean here(); }

    /** 核对过的那个文件：path、name、size，要存的还有 part。size 负的是来取。不行就抛出座舱说的原因。整个存储都能碰，所以只给正连着的那台手机 */
    static JSONObject find(PhoneDeck.Deck deck, Whose phone, JSONObject o, long size) throws IOException {
        if (!phone.here()) throw new IOException("手机没有连着车机，连上再传");
        JSONObject r;
        try { r = new JSONObject(deck.file(o.optString("root"), o.optString("path"), size)); } catch (JSONException e) { throw new IOException("座舱的回答看不懂，再试一次"); }
        if (!r.isNull("error")) throw new IOException(r.optString("error"));
        // 安卓的 optString 碰到 null 会给出 "null" 四个字母，那就成了一个真的文件名
        if (r.isNull("path") || r.optString("path").length() == 0 || size >= 0 && (r.isNull("part") || r.optString("part").length() == 0)) throw new IOException("座舱的回答看不懂，再试一次");
        return r;
    }

    static InputStream open(JSONObject at) throws IOException {
        try { return new FileInputStream(at.optString("path")); } catch (FileNotFoundException e) { throw new IOException("系统不让读这个文件"); }
    }

    /** 先写进 part，收完整了才改成正式的名字：断了不留半截，同名的不覆盖。返回最后叫什么 */
    static String take(JSONObject at, InputStream in, long size) throws IOException {
        File part = new File(at.optString("part")), f = new File(at.optString("path"));
        try {
            try { save(in, size, part); } catch (FileNotFoundException e) { throw new IOException("系统不让存到这里"); }
            String n = f.getName();
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 ? n.substring(dot) : "";
            // 收的这一会儿，别处可能放进来一个同名的
            for (int i = 2; f.exists(); i++) f = new File(part.getParentFile(), n.substring(0, n.length() - ext.length()) + " (" + i + ")" + ext);
            if (!part.renameTo(f)) throw new IOException("保存失败");
            return f.getName();
        } finally { part.delete(); }
    }

    static void save(InputStream in, long size, File to) throws IOException {
        FileOutputStream o = new FileOutputStream(to);
        try {
            byte[] b = new byte[65536];
            for (long left = size; left > 0; ) {
                int k = in.read(b, 0, (int) Math.min(b.length, left));
                if (k < 0) throw new IOException("传输中断，请重试");
                o.write(b, 0, k);
                left -= k;
            }
        } finally { o.close(); }
    }

    /** 主题、模板的缩略图在安装包里的哪里。名字只认小写字母、数字和横线，走不到别的文件夹去 */
    static String thumb(String name) throws IOException {
        if (!name.matches("[a-z0-9-]{1,40}")) throw new IOException("没有这张图");
        return "cockpit/web/art/thumb/" + name + ".webp";
    }
}
