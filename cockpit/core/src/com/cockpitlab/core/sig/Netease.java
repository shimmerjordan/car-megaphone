package com.cockpitlab.core.sig;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.Map;

/** 网易云音乐网页用的搜索和歌词，不登录也回答。两分钟里问上二十来首就会叫停，一刻钟都不放行（2027-01-02 问过），所以排在最后。 */
public final class Netease extends Site {
    Netease(Platform pf) { super(pf, "网易云音乐", "https://music.163.com/api", 1000, "netease"); }

    @Override String look(Tune t, long ms, StringBuilder how) throws IOException, InterruptedException { return search(site + "/search/get/web?type=1&limit=10&offset=0&s=", t, ms, how); }

    @Override void list(Object r, Pick p) throws IOException {
        for (Object o : Json.arr(Json.obj(good(r).get("result")).get("songs"))) {
            Map<String, Object> m = Json.obj(o);
            p.see(Json.str(m, "name", ""), QqMusic.names(m.get("artists")), Json.str(Json.obj(m.get("album")), "name", ""), Json.num(m, "duration", 0) / 1000, String.valueOf((long) Json.num(m, "id", 0)), null);
        }
    }

    @Override String words(String id) throws IOException, InterruptedException {
        return Json.str(Json.obj(good(ask(site + "/song/lyric?os=pc&lv=-1&tv=-1&id=" + id)).get("lrc")), "lyric", "");
    }

    /** 不让问的时候也回 200，里面的 code 不是 200：405、406 是“操作频繁，请稍候再试” */
    private Map<String, Object> good(Object r) throws IOException {
        Map<String, Object> m = Json.obj(r);
        int code = (int) Json.num(m, "code", -1);
        if (code == 405 || code == 406) throw rest("让等一会儿再找", 900, null);
        if (code != 200) throw rest("不让找，回了 " + code, 900, null);
        return m;
    }
}
