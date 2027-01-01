package com.car.talk;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 手机上「座舱」那几页、「文件」里整个车机存储要办的事，原样转给座舱。哪些能办由座舱那头定，见 core 的 PhoneSide。
 * 会等座舱起来，所以一件事一个线程，不和喊话、调音量挤在一起。
 */
final class PhoneDeck {
    /** 一次最多这么长（删几百个文件也够），最多同时办几件 */
    private static final int LONG = 100000, MOST = 4;
    private static final AtomicInteger busy = new AtomicInteger();

    /** 座舱那一头，都会等：phone 一句 JSON 进、一句 JSON 出；file 核对要取要存的文件，见 {@link PhoneDisk} */
    interface Deck {
        String phone(String json);
        String file(String root, String path, long size);
    }

    private PhoneDeck() { }

    static JSONObject ask(Deck deck, JSONObject b) {
        String s = b.toString();
        if (s.length() > LONG) return no("一次选得太多了，分几次来");
        try {
            if (busy.incrementAndGet() > MOST) return no("上一件事还没做完，等一下再试");
            JSONObject r = new JSONObject(deck.phone(s));
            return r.put("ok", r.isNull("error"));
        } catch (JSONException e) {
            return no("座舱的回答看不懂，再试一次");
        } finally { busy.decrementAndGet(); }
    }

    private static JSONObject no(String why) {
        try { return new JSONObject().put("ok", false).put("error", why); } catch (JSONException e) { return new JSONObject(); }
    }
}
