package com.car.talk.phone;

import android.content.SharedPreferences;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.webkit.JavascriptInterface;

import com.car.talk.link.Again;
import com.car.talk.link.AppVersion;
import com.car.talk.link.CarShop;
import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.car.talk.link.Tell;
import com.car.talk.link.Update;
import com.car.talk.link.VoiceShop;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 界面（assets/ui/ui.js）能调的东西。
 *   car/…  原样转给车机，和车机自己的界面用同一套接口（只开放一部分，见车机端 PhoneLink）
 *   me/…   手机自己的
 * 立刻有结果的直接返回，慢的先返回 {sync:false}，好了再回调 __res。
 */
final class Host {
    private final MainActivity ui;
    private final Hub hub;
    private final SharedPreferences sp;
    private final ExecutorService pool = Executors.newCachedThreadPool();

    Host(MainActivity a) {
        ui = a;
        hub = Hub.get(a);
        sp = a.getSharedPreferences("phone", Context.MODE_PRIVATE);
    }

    /** 定时来拉的不记，别的都记一笔，排查时好对时间 */
    private static final List<String> POLL = Arrays.asList("me/state", "me/bar", "me/buzz", "me/ls", "me/bg", "car/state", "car/setup", "car/scene", "car/music", "car/say", "car/takes", "car/bg", "me/at"),
            /* 打的字、密钥在里面，只记是哪一种操作；光是来看看的不记 */
            SHY = Arrays.asList("me/tts", "me/mind", "me/morph", "me/shop", "car/book", "car/cars", "car/morph", "me/logs");
    /** 看看座舱的状态、文件夹里有什么、画面挪了地方，也算来看看的 */
    private static boolean look(String path, JSONObject b) {
        String op = b.optString("op");
        return POLL.contains(path) || op.equals("shown") || op.length() == 0 && path.matches("me/mind|me/morph|car/book|car/cars|car/morph")
                || path.equals("car/deck") && (b.optString("act").matches("state|looks|job") || b.optString("do").matches("list|count")) || path.equals("me/eye") && op.matches("place|watch");
    }
    /** 记下来的那几个字。文件名、写的字不记 */
    private static String brief(String path, JSONObject b) {
        if (b.has("path") && path.matches("me/(get|send)")) return b.optString("kind") + " " + b.optString("root");
        if (!path.equals("car/deck")) return SHY.contains(path) ? b.optString("op") : null;
        StringBuilder s = new StringBuilder(b.optString("act"));
        for (String k : new String[]{"do", "out", "on", "set"}) if (b.has(k)) s.append(' ').append(b.opt(k));
        return s.toString();
    }

    @JavascriptInterface public String call(String s) {
        try {
            JSONObject r = new JSONObject(s);
            final int id = r.optInt("id");
            final String path = r.optString("path");
            JSONObject b0 = r.optJSONObject("body");
            final JSONObject b = b0 == null ? new JSONObject() : b0;
            if (!look(path, b)) {
                String few = brief(path, b), more = " " + (few == null ? b : few);
                Log.i("点了", path + (more.length() > 400 ? more.substring(0, 400) + "…" : more));
                Log.did("手机", path + (few == null ? Log.brief(b) : " " + few));
                if (!path.equals("me/up")) hub.acted = SystemClock.elapsedRealtime();
            }
            if (path.startsWith("car/")) {
                hub.link.call(path.substring(4), b, new CarLink.Reply() { @Override public void on(JSONObject d) { back(id, d); } });
                return "{\"sync\":false}";
            }
            JSONObject d = quick(path, b);
            if (d != null) return new JSONObject().put("sync", true).put("data", d).toString();
            pool.execute(new Runnable() { @Override public void run() {
                JSONObject x;
                try { x = slow(path, b); }
                catch (IOException e) { x = CarLink.err(e.getMessage()); }
                catch (Exception e) { x = CarLink.err("操作失败：" + e); }
                back(id, x);
            } });
            return "{\"sync\":false}";
        } catch (JSONException e) { return "{\"sync\":true,\"data\":{\"ok\":false}}"; }
    }

    /** 「音波序号|新的高度|状态」，每帧来取 */
    @JavascriptInterface public String live(int from) { return Meter.since(from) + "|" + hub.talker.bits(); }

    private void back(int id, JSONObject d) { ui.js("__res(" + id + "," + (d == null ? CarLink.err("车机没有响应") : d) + ")"); }

    private static final String SINGING = "正在当 K 歌话筒，请先关闭";

    private static JSONObject ok() throws JSONException { return new JSONObject().put("ok", true); }
    private static JSONObject done(String why) throws JSONException { return why == null ? ok() : CarLink.err(why); }

    private JSONObject quick(String path, JSONObject b) throws JSONException {
        switch (path) {
            case "me/state": return state();
            case "me/at": Log.did("手机", Log.spot(b.optString("at"))); return ok();
            case "me/find": hub.link.again(); return ok();
            case "me/join": {
                String host = b.optString("host").trim();
                int port = b.optInt("port", Wire.TCP), i = host.indexOf(':');
                if (i > 0) { try { port = Integer.parseInt(host.substring(i + 1)); } catch (NumberFormatException e) { return CarLink.err("端口不对"); } host = host.substring(0, i); }
                if (!host.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return CarLink.err("地址格式不对，例如 192.168.43.1");
                Finder.Car c = new Finder.Car();
                c.host = host;
                c.port = port;
                for (Finder.Car x : hub.link.found) if (x.host.equals(host) && x.port == port) c = x;
                hub.link.join(c);
                return ok();
            }
            case "me/cancel": hub.link.cancelPair(); return ok();
            case "me/leave": hub.quit(); return ok();
            case "me/forget": hub.link.forget(b.optString("id")); return ok();
            /* K 歌话筒：on 开关，to 声音从哪里出来（in 总在车内 / song 跟着歌），vol 话筒音量 */
            case "me/sing": {
                if (b.has("vol")) { hub.singer.vol(b.optInt("vol")); return ok(); }
                if (b.optBoolean("on")) ui.askNotice();
                return done(hub.sing(b.optBoolean("on"), "in".equals(b.optString("to")) ? "in" : "song"));
            }
            case "me/hold": return b.optBoolean("on") && hub.singer.on() ? CarLink.err(SINGING) : done(hub.talker.hold(b.optBoolean("on"), b.optBoolean("drop")));
            case "me/always": {
                if (b.optBoolean("on") && hub.singer.on()) return CarLink.err(SINGING);
                if (b.optBoolean("on")) ui.askNotice();
                return done(hub.talker.always(b.optBoolean("on")));
            }
            case "me/set": {
                SharedPreferences.Editor e = sp.edit();
                for (String k : new String[]{"defer", "nr", "awake", "opened", "guided", "deck", "said_mic", "said_song"}) if (b.has(k)) e.putBoolean(k, b.optBoolean(k));
                if (b.optBoolean("noticed")) e.putInt("noticed", AppVersion.CODE);
                if (b.has("lettered")) e.putString("lettered", b.optString("lettered"));          // 作者的话看过哪一封
                if (b.has("sense")) e.putInt("sense", Math.max(0, Math.min(2, b.optInt("sense"))));
                if (b.has("mode")) e.putString("mode", "open".equals(b.optString("mode")) ? "open" : "hold");
                /* 喊话页的大键，声音从车外还是车内出来。换了一边，开着的那边先关 */
                if (b.has("to")) {
                    boolean in = "in".equals(b.optString("to"));
                    e.putString("to", in ? "in" : "out");
                    if (in) hub.hush(); else hub.singer.on(false);
                }
                e.apply();
                hub.changed();
                return ok();
            }
            case "me/mic": ui.askMic(); return ok();
            case "me/wifi": return done(ui.view(new android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)));
            case "me/pick": ui.pick(b.optString("type", "*/*")); return ok();
            case "me/send": hub.files.send(b.optString("kind"), b.optString("root"), b.optString("path")); return ok();
            case "me/get": {
                if (!ui.canSave()) return CarLink.err("请允许存储权限后重试");
                hub.files.get(b.optString("kind"), b.optString("name"), b.optString("id"), b.optLong("size"), b.optString("root"), b.optString("path"));
                return ok();
            }
            case "me/drop": hub.files.cancel(b.optInt("id")); return ok();
            case "me/open": return done(ui.view(hub.files.view(b.optInt("id"))));
            case "me/rec": {
                String op = b.optString("op");
                if ("start".equals(op)) return hub.singer.on() ? CarLink.err(SINGING) : done(hub.talker.phraseStart());
                if ("stop".equals(op)) {
                    hub.voice.keep(hub.talker.phraseStop());
                    JSONArray o = new JSONArray();
                    if (hub.voice.ms() > 300) for (int v : hub.voice.outline()) o.put(v);
                    return hub.voice.ms() > 300 ? ok().put("ms", hub.voice.ms()).put("wave", o) : CarLink.err("没有录到声音，请靠近一点重录");
                }
                if ("play".equals(op)) { hub.voice.listen(); return ok(); }
                if ("drop".equals(op)) { hub.talker.phraseStop(); hub.voice.hush(); return ok(); }
                return null;
            }
            case "me/up": return up(b, "car".equals(b.optString("who")) ? hub.cars : hub.mine);
            /* 替车机下音色，下好就传过去：get 下 id，all 是全部，use = 传到以后就用它 / cancel 不下了。正在下什么在 me/state 里 */
            case "me/voice": {
                String id = b.optString("id");
                if (b.optString("op").equals("get")) {
                    if (b.optBoolean("use")) hub.voiceWant = id;
                    hub.shop.get(id);
                } else if (b.optString("op").equals("cancel")) { hub.voiceWant = ""; hub.shop.cancel(); }
                return ok().put("list", VoiceShop.list());
            }
            case "me/logs": {
                ui.canSave();                // 老手机要问一次。不允许也照样导，只是存不进「下载」
                if (b.optBoolean("again")) hub.files.again(); else hub.files.logs(b.optJSONObject("say"), b.optBoolean("have"));
                return ok();
            }
            case "me/share": return done(ui.view(hub.files.share(hub.files.pack(), "application/zip")));
            case "me/quit": hub.leave(); return ok();
            case "me/bg": return ok().put("bg", hub.back.json());
            /* AI 助手，op 见 Mind.handle；look 看看会发什么、give 也给车机用，要等一会儿 */
            case "me/mind": return b.optString("op").matches("look|give") ? null : hub.mind.handle(b).put("car", hub.twin.json());
            /* 变声的账号，没连着车机时先存在手机上 */
            case "me/morph": return hub.morph(b);
            /* 打开网页：申请密钥、作者主页、参考的项目、提意见 */
            case "me/web": {
                String url = b.optString("url");
                return url.startsWith("https://") ? done(ui.view(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))) : CarLink.err("网页打不开");
            }
            /* 看车上的摄像头。open 开始看：list 是四个位置各看哪一路，空的不看，位置不能串；at 是各画在哪，x、y、宽、高，w 是网页多宽 /
               watch 换看哪几路 / tap 点了一下，没画面的马上再试 / place 挪地方 / turn 横过来、竖回来 / shot 存进相册，only 是只要第几个位置，name 是哪一路 / close 不看了。
               画面怎么样了由 __eye 告诉界面 */
            case "me/eye":
                if (b.optString("op").equals("shot")) return ui.canSave() ? null : CarLink.err("请允许存储权限后重试");
                ui.eye(b);
                return ok();
            /* 座舱主题、模板的小图：names 要哪几张，have 是已经有的，没有的去车机取，取到了 __thumb 说一声 */
            case "me/thumb": return ok().put("have", hub.thumbs.need(b.optJSONArray("names")));
            case "me/buzz": ui.buzz(); return ok();
            case "me/bar": ui.bar(b.optString("top"), b.optString("bottom"), b.optBoolean("dark")); return ok();
            default: return null;
        }
    }

    private JSONObject slow(String path, JSONObject b) throws IOException, JSONException {
        switch (path) {
            case "me/rec": return hub.files.blob("save".equals(b.optString("op")) ? "voice" : "play", name(b, "手机录音"), hub.voice.wav(), true);
            case "me/tts": {
                String t = b.optString("text").trim();
                if (t.length() == 0) return CarLink.err("请输入文字");
                byte[] wav = hub.voice.speak(t);
                return hub.files.blob("save".equals(b.optString("op")) ? "voice" : "play", t.length() > 24 ? t.substring(0, 24) : t, wav, false);
            }
            case "me/mind": {
                if (b.optString("op").equals("look")) return ok().put("text", hub.mind.look(b.optString("acts")));
                String why = hub.twin.give();
                return why.length() > 0 ? CarLink.err(why) : hub.mind.json().put("car", hub.twin.json());
            }
            /* 背景：take 收拾刚挑的那个，等着取景 / set 用上、调位置 / clear 不用了（own 换回自带的） / send 传给车机 */
            case "me/bg/take": {
                Files.Job j = hub.files.first();
                if (j == null) return CarLink.err("请重新选择");
                return ok().put("bg", ("car".equals(b.optString("to")) ? hub.carBack : hub.back).take(j.uri, j.name));
            }
            case "me/bg/set": hub.back.set(b); return ok().put("bg", hub.back.json());
            case "me/bg/clear": hub.back.clear(b.optBoolean("own")); return ok().put("bg", hub.back.json());
            case "me/bg/send": {
                File f = hub.carBack.ready();
                if (f == null) return CarLink.err("请重新选择");
                if (!hub.link.on()) return CarLink.err("请先连接车机");
                hub.files.back(f, b.optString("name"), b);
                return ok();
            }
            case "me/eye": {
                Bitmap m = ui.shot(b.optInt("only", -1));
                if (m == null) return CarLink.err("现在没有画面，截不了");
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                m.compress(Bitmap.CompressFormat.JPEG, 92, o);
                m.recycle();
                hub.files.album(new ByteArrayInputStream(o.toByteArray()), new SimpleDateFormat("'车外 'yyyyMMdd_HHmmss", Locale.US).format(new Date()) + (b.optString("name").matches("[\\u4e00-\\u9fa5\\w ]{1,20}") ? " " + b.optString("name") : "") + ".jpg");
                return ok();
            }
            case "me/thanks": {
                if (!ui.canSave()) return CarLink.err("请允许存储权限后重试");
                try (java.io.InputStream in = Own.open("ui/thanks.png")) { hub.files.album(in, "鸣野赞赏码.png"); }
                return ok();
            }
            /* 车型配置：online 网上有哪些 / fetch 取一份 / open 刚挑的那个文件 / save 存进「下载」 / share 发给别人。是不是真的配置由车机核对 */
            case "me/cars": switch (b.optString("op")) {
                case "online": return ok().put("list", CarShop.list(b.optString("model")));
                case "fetch": return ok().put("text", CarShop.get(b.optString("id")));
                case "open": return ok().put("text", hub.files.text());
                case "save":
                    if (!ui.canSave()) return CarLink.err("请允许存储权限后重试");
                    hub.files.keep(b.optString("text"), b.optString("name"));
                    return ok();
                default: return done(ui.view(hub.files.share(hub.files.write(b.optString("text"), b.optString("name")), "application/json")));
            }
            case "me/ls": return hub.files.ask(new JSONObject().put("op", "list").put("kind", b.optString("kind")));
            case "me/rm": return hub.files.ask(new JSONObject().put("op", "del").put("kind", b.optString("kind")).put("name", b.optString("name")));
            default: return CarLink.err("没有这个功能");
        }
    }

    /**
     * 软件更新：check 查一次 / go 更新，车机的下好就传过去，big = 要带全部音色的 / cancel 不下了 / later 忽略 / skip 忽略此版本 /
     * now 不等了，马上换 / install 走系统安装器 / again 把现在这一版重新安装一次 / moved 请换新安装包的提示看过了 / push 再传一次给车机 / shown 界面画出来了
     */
    private JSONObject up(JSONObject b, Update u) throws JSONException {
        switch (b.optString("op")) {
            case "check": hub.mine.check(); break;
            case "go":
                if (b.has("big")) u.want(b.optBoolean("big"));
                u.go();
                break;
            case "cancel": u.cancel(); break;
            case "later": u.later(); break;
            case "skip": u.skip(); break;
            case "moved": u.moved(); break;
            case "now":
                hub.singer.on(false);
                hub.talker.always(false);
                hub.talker.hold(false, true);
                Again.now(hub.swap);
                break;
            case "install": ui.install(false); break;
            case "again": case "reload": ui.again("reload".equals(b.optString("op"))); break;
            case "push": {
                File f = hub.cars.ready();
                if (f == null) return CarLink.err("安装包不存在，请重新下载");
                if (!hub.link.on()) return CarLink.err("请先连接车机");
                hub.files.push(f);
                break;
            }
            case "shown": {
                String s = hub.mine.shown();
                if (s.length() > 0) hub.toast(s);
            }
        }
        return ok();
    }

    private static String name(JSONObject b, String def) {
        String n = b.optString("name").trim();
        return n.length() == 0 ? def : n;
    }

    /** 这台是车机，不是手机 */
    private boolean onCar() {
        return ui.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_AUTOMOTIVE) || android.os.Build.MODEL.toLowerCase().matches(".*sa(8155|8195|8255|8295|6155).*");
    }

    private JSONObject state() throws JSONException {
        CarLink l = hub.link;
        JSONArray found = new JSONArray(), cars = new JSONArray();
        for (Finder.Car c : l.found) found.put(new JSONObject().put("name", c.name).put("host", c.host).put("port", c.port).put("known", c.known));
        for (Finder.Car c : l.cars()) cars.put(new JSONObject().put("id", c.id).put("name", c.name).put("host", c.host));
        Finder.Car c = l.car;
        return ok().put("phase", l.phase).put("why", l.why).put("code", l.code).put("car", l.carName).put("host", c == null ? "" : c.host).put("version", AppVersion.show(l.version))
                .put("found", found).put("cars", cars).put("lan", CarLink.ON.equals(l.phase) || Finder.anyLan(ui))
                .put("busy", l.busy).put("own", l.own).put("air", l.air).put("song", l.song)
                .put("mode", sp.getString("mode", "hold")).put("to", sp.getString("to", "out")).put("opened", sp.getBoolean("opened", false)).put("always", hub.talker.always()).put("sing", hub.singer.json())
                .put("ms", hub.singer.on() ? System.currentTimeMillis() - hub.singer.since() : hub.talker.on() || hub.talker.recording() ? System.currentTimeMillis() - hub.talker.since() : 0)
                .put("defer", sp.getBoolean("defer", false)).put("sense", sp.getInt("sense", 1)).put("nr", sp.getBoolean("nr", true)).put("awake", sp.getBoolean("awake", true))
                .put("noticed", sp.getInt("noticed", 0) >= AppVersion.CODE).put("guided", sp.getBoolean("guided", false)).put("lettered", sp.getString("lettered", "")).put("deck", sp.getBoolean("deck", false)).put("wrong", onCar())
                .put("said", new JSONObject().put("mic", sp.getBoolean("said_mic", false)).put("song", sp.getBoolean("said_song", false)))
                .put("shop", hub.shop.json(hub.voiceWant)).put("bg", hub.back.brief()).put("mic", hub.talker.allowed()).put("jobs", hub.files.json()).put("app", AppVersion.TEXT).put("ai", hub.mind.on()).put("morph", hub.morphJson()).put("tell", Tell.on())
                .put("up", new JSONObject().put("phone", hub.mine.json(AppVersion.NAME)).put("car", hub.cars.json(l.version)))
                .put("dark", (ui.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
    }
}
