package com.cockpitlab.core.sig;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/**
 * lrclib.net，大家一起攒的歌词，谁都能问。它按整个词找：歌名后面多带一个歌手就一条也没有，繁体和简体也不算同一个词（2027-01-02 问过）。
 * 所以一步一步放宽了问，有合适的就停。
 */
public final class Lrclib extends Site {
    Lrclib(Platform pf) { super(pf, "lrclib.net", "https://lrclib.net/api", 2000, "lrclib"); }

    @Override String look(Tune t, long ms, StringBuilder how) throws IOException, InterruptedException {
        long sec = Math.round(ms / 1000.0);
        boolean who = !t.singer.isEmpty();
        String other = Han.other(t.name), s = "";
        // 时长不在一秒到一小时之间，那边说是写错了
        if (who && sec >= 1 && sec <= 3600) s = step("准确的", site + "/get?track_name=" + enc(t.full) + "&artist_name=" + enc(t.by) + "&duration=" + sec, t, ms, how);
        if (s.isEmpty() && who) s = step("歌名加歌手", site + "/search?track_name=" + enc(t.name) + "&artist_name=" + enc(t.singer), t, ms, how);
        if (s.isEmpty() && !t.words.equals(t.name)) s = step("到处找", site + "/search?q=" + enc(t.words), t, ms, how);
        if (s.isEmpty()) s = step("只按歌名", site + "/search?track_name=" + enc(t.name), t, ms, how);
        if (s.isEmpty() && !other.equals(t.name)) s = step("换繁体或简体", site + "/search?track_name=" + enc(other), t, ms, how);
        return s;
    }

    @Override void list(Object r, Pick p) {
        for (Object o : r instanceof Map ? Collections.singletonList(r) : Json.arr(r)) {
            Map<String, Object> m = Json.obj(o);
            p.see(Json.str(m, "trackName", ""), Json.str(m, "artistName", ""), Json.str(m, "albumName", ""), Json.num(m, "duration", 0), "", Json.str(m, "syncedLyrics", ""));
        }
    }
}
