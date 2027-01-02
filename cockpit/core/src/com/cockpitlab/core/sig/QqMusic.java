package com.cockpitlab.core.sig;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * QQ 音乐网页用的两个接口，不登录也回答。车上自带的播放器放的就是它的歌，歌名、长短、快慢都对得上。
 * 先拿搜索框底下的提示，头几首的编号就在里面；再一次问清这几首多长、歌词是什么。正式的搜索要四五秒，还常常回 500（2027-01-02 问过），不用。
 */
public final class QqMusic extends Site {
    /** 问长短和歌词的地址 */
    public volatile String site2 = "https://u.y.qq.com/cgi-bin/musicu.fcg";

    QqMusic(Platform pf) { super(pf, "QQ 音乐", "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg", 300, "qqmusic"); }

    @Override String look(Tune t, long ms, StringBuilder how) throws IOException, InterruptedException { return search(site + "?format=json&key=", t, ms, how); }

    @Override void list(Object r, Pick p) throws IOException, InterruptedException {
        List<Object> l = Json.arr(Json.obj(Json.obj(good(r).get("data")).get("song")).get("itemlist"));
        if (l.isEmpty()) return;
        Map<String, Object> q = Json.map();
        for (int i = 0; i < Math.min(4, l.size()); i++) {
            String id = Json.str(Json.obj(l.get(i)), "mid", "");
            q.put("s" + i, Json.map("module", "music.pf_song_detail_svr", "method", "get_song_detail_yqq", "param", Json.map("song_mid", id)));
            q.put("w" + i, Json.map("module", "music.musichallSong.PlayLyricInfo", "method", "GetPlayLyricInfo", "param", Json.map("songMID", id)));
        }
        Map<String, Object> a = good(ask(site2 + "?format=json&data=" + enc(Json.write(q))));
        for (int i = 0; a.containsKey("s" + i); i++) {
            Map<String, Object> m = Json.obj(data(a, "s" + i).get("track_info")), w = data(a, "w" + i);
            p.see(Json.str(m, "title", ""), names(m.get("singer")), Json.str(Json.obj(m.get("album")), "name", ""), Json.num(m, "interval", 0), "", text(w));
        }
    }

    private static Map<String, Object> data(Map<String, Object> a, String k) { return Json.obj(Json.obj(a.get(k)).get("data")); }

    /** 加了密的不去解 */
    private static String text(Map<String, Object> w) throws IOException {
        if (Json.num(w, "crypt", 0) != 0) return "";
        try { return new String(Base64.getDecoder().decode(Json.str(w, "lyric", "")), "UTF-8"); } catch (IllegalArgumentException e) { return ""; }
    }

    /** 不让问的时候也回 200，里面的 code 不是 0 */
    private Map<String, Object> good(Object r) throws IOException {
        Map<String, Object> m = Json.obj(r);
        int code = (int) Json.num(m, "code", -1);
        if (code != 0) throw rest("不让找，回了 " + code, 900, null);
        return m;
    }

    /** 几个歌手用斜杠连起来 */
    static String names(Object l) {
        StringBuilder b = new StringBuilder();
        for (Object o : Json.arr(l)) b.append(b.length() == 0 ? "" : "/").append(Json.str(Json.obj(o), "name", ""));
        return b.toString();
    }
}
