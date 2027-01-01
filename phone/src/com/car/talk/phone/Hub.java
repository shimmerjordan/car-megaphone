package com.car.talk.phone;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import com.car.talk.link.Again;
import com.car.talk.link.Backdrop;
import com.car.talk.link.Book;
import com.car.talk.link.Log;
import com.car.talk.link.Mind;
import com.car.talk.link.MorphSet;
import com.car.talk.link.Tell;
import com.car.talk.link.Update;
import com.car.talk.link.VoiceShop;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

/** 整个手机端的中枢，进程里只有一个。界面关了它还在：话筒一直开着时靠它和 {@link MicService} 撑着 */
final class Hub implements CarLink.Ear, Talker.Ear, Singer.Ear, Files.Ear, Twin.Ear {
    private static Hub I;
    static synchronized Hub get(Context c) {
        if (I == null) I = new Hub(c.getApplicationContext());
        return I;
    }

    final Context app;
    final CarLink link;
    final Talker talker;
    final Singer singer;
    final Files files;
    final Voice voice;
    /** 手机端自己的更新；替车机下的更新，下好就传过去 */
    final Update mine, cars;
    /** 替车机下载音色，下好就传过去 */
    final VoiceShop shop;
    /** 传过去以后换成这个音色 */
    volatile String voiceWant = "";
    /** 手机端自己的背景；替车机挑的背景，取好景就传过去 */
    final Backdrop back, carBack;
    /** 手机自己的 AI 助手。车机没有网时，手机的照样能用 */
    final Mind mind;
    /** 和车机对一对：信号记忆库、AI 设置 */
    final Twin twin;
    /** 座舱的主题、模板长什么样，小图从车机取 */
    final Thumbs thumbs;
    /** 没连车机时填的变声账号。连上就送过去，送到了手机上不留 */
    private final MorphSet morph;
    /** 上次没送成是为什么 */
    private volatile String morphWhy = "";
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile MainActivity ui;

    private Hub(Context c) {
        app = c;
        Tell.load(c);
        link = new CarLink(c, this);
        talker = new Talker(c, link, this);
        singer = new Singer(c, link, this);
        files = new Files(c, link, this);
        voice = new Voice(c);
        mine = new Update(c, "phone", new Update.Ear() {
            @Override public void changed() { Hub.this.changed(); }
            @Override public void got(File f) {
                if (f == null) { Again.soon(swap); return; }
                MainActivity a = ui;
                if (a != null) a.install(false); else toast("新版已下载，请打开「鸣野」安装");
            }
        });
        cars = new Update(c, "car", new Update.Ear() {
            @Override public void changed() { Hub.this.changed(); }
            @Override public void got(File f) { if (link.on()) files.push(f); }
        });
        shop = new VoiceShop(new File(c.getCacheDir(), "voices"), new VoiceShop.Ear() {
            @Override public void changed() { Hub.this.changed(); }
            @Override public void got(String id, File zip) throws IOException { files.hand(zip, id.equals(voiceWant) ? id : ""); }
        });
        mine.clean();
        thumbs = new Thumbs(new File(c.getCacheDir(), "thumb"), link, new Thumbs.Ear() {
            @Override public void got() { MainActivity a = ui; if (a != null) a.js("window.__thumb&&__thumb()"); }
        });
        back = new Backdrop(c, "bg", true, true, new Backdrop.Ear() {
            @Override public void changed() { MainActivity a = ui; if (a != null) a.look(); Hub.this.changed(); }
            @Override public boolean busy() { return false; }        // 手机放得动；「一直开着」时也不该一直停住
        });
        carBack = new Backdrop(c, "bgcar", false, false, null);
        mind = new Mind(new File(c.getNoBackupFilesDir(), "mind.json"), link.id(), new Mind.Ear() {
            @Override public void changed() {
                if (mindAt != mind.at()) { mindAt = mind.at(); twin.sync(); }
                Hub.this.changed();
            }
            @Override public String facts() { return Brief.text(app, Hub.this); }
        });
        mindAt = mind.at();
        morph = new MorphSet(new File(c.getNoBackupFilesDir(), "morph.json"));
        twin = new Twin(c.getSharedPreferences("phone", Context.MODE_PRIVATE), link, mind, new Book(new File(c.getFilesDir(), "signals.json"), null), this);
    }
    private volatile long mindAt;

    // ---------------------------------------------------------------- 界面来了、走了

    /** @param open 用户打开的；不然就是从自己带去的那一页回来 */
    void attach(MainActivity a, boolean open) {
        ui = a;
        main.removeCallbacks(rest);
        link.open();
        if (open) mine.open();
    }

    /** 离开界面一会儿、又没有话筒开着、没有文件在传、不是在等车机点允许，就断开，不占着车机 */
    void detach(MainActivity a) {
        if (ui != a) return;
        ui = null;
        talker.hold(false, true);
        talker.phraseStop();
        voice.hush();
        main.postDelayed(rest, 8000);
    }

    private final Runnable rest = new Runnable() {
        @Override public void run() {
            if (ui != null) return;
            if (talker.always() || singer.on() || files.busy() || shop.busy() || CarLink.PAIR.equals(link.phase)) main.postDelayed(this, 8000);
            else link.close();
        }
    };

    /** 上一次点东西是什么时候 */
    volatile long acted;

    /** 换上新版要重启一下：等到没在说话、没在传，也没人正在点 */
    final Again.Host swap = new Again.Host() {
        @Override public boolean busy() {
            MainActivity a = ui;
            return talker.on() || talker.recording() || singer.on() || files.busy() || cars.busy() || shop.busy() || mind.busy() || a != null && a.watching() || CarLink.PAIR.equals(link.phase) || SystemClock.elapsedRealtime() - acted < 4000;
        }
        @Override public Activity ui() { return ui; }
    };

    /** 完全退出：先把话筒、连接、后台服务都收了，再结束自己 */
    void leave() {
        Log.w("Hub", "完全退出");
        Log.did("手机", "完全退出");
        quit();
        MicService.quit(app);
        main.post(new Runnable() {
            @Override public void run() {
                for (android.app.ActivityManager.AppTask t : app.getSystemService(android.app.ActivityManager.class).getAppTasks()) t.finishAndRemoveTask();
            }
        });
        new Thread(new Runnable() {
            @Override public void run() {
                SystemClock.sleep(900);
                Log.flush(500);
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, "leave").start();
    }

    /** 主动断开或从最近任务里划掉了 */
    void quit() {
        singer.on(false);
        hush();
        link.close();
    }

    /** 麦克风一次只能给一边用。@param to 声音从哪里出来，见 {@link Singer} @return 没开成的原因 */
    String sing(boolean on, String to) {
        if (!on) { singer.on(false); return null; }
        if (!talker.allowed()) return "没有麦克风权限";
        hush();
        talker.phraseStop();
        singer.open(to);
        return null;
    }

    /** 往车外说的都停下 */
    void hush() {
        talker.always(false);
        talker.hold(false, true);
    }

    // ---------------------------------------------------------------- 有变化告诉界面

    private final Runnable tell = new Runnable() {
        @Override public void run() { MainActivity a = ui; if (a != null) a.js("window.__me&&__me()"); }
    };
    private String was = "";

    /** 可能一秒来很多次，攒一攒再说 */
    @Override public void changed() {
        main.removeCallbacks(tell);
        main.postDelayed(tell, 30);
        String now = link.phase;
        boolean met = now.equals(CarLink.ON) && !was.equals(now);
        was = now;
        if (!met) return;
        talker.tellAlways();      // 重连上了，车机那边要重新知道
        twin.met();
        files.met();
        morphSend();
        MainActivity a = ui;
        if (a != null) a.met();
    }

    // ---------------------------------------------------------------- 变声的账号

    /** 没连着车机时用的，op 和车机的 /api/morph 一样：空 = 看看 / save / voice / off。连着时界面直接调车机的 */
    JSONObject morph(JSONObject b) throws JSONException {
        String op = b.optString("op"), why = "";
        if (op.equals("save")) why = morph.save(b);
        else if (op.equals("voice")) why = morph.has() ? morph.save(new JSONObject().put("voice", b.optString("voice"))) : "请先填写账号";
        else if (op.equals("off")) { morph.drop(); morphWhy = ""; }
        if (why.length() > 0) return CarLink.err(why);
        if (op.length() > 0) {
            changed();
            morphSend();              // 填的时候刚好连上了
        }
        return morph.json().put("ok", true).put("why", morphWhy);
    }
    /** 放在状态里的，没有账号 */
    JSONObject morphJson() throws JSONException { return new JSONObject().put("has", morph.has()).put("voice", morph.voice()).put("why", morphWhy); }

    private void morphSend() {
        if (!morph.has() || !link.on()) return;
        final JSONObject all = morph.whole();
        try {
            JSONObject b = new JSONObject(all.toString()).put("op", "save");
            if (morph.voice().length() == 0) b.remove("voice");          // 手机上没选，车机上选的照旧
            link.call("morph", b, new CarLink.Reply() {
                @Override public void on(JSONObject d) {
                    boolean ok = d != null && d.optBoolean("ok");
                    morphWhy = ok ? "" : d == null ? "车机没有响应" : d.optString("error");
                    if (ok && morph.whole() == all) morph.drop();          // 送的时候又改过的，下次再送
                    if (!ok) Log.w("Morph", "变声账号没送到车机: " + morphWhy);
                    else if (!d.optBoolean("late")) toast("变声账号已发到车机。" + (d.optBoolean("fine") ? "" : d.optString("say")));
                    changed();
                }
            });
        } catch (JSONException ignore) { }
    }

    @Override public void toast(String text) { tell(text, false); }
    @Override public void warn(String text) { tell(text, true); }

    private void tell(final String text, final boolean warn) {
        Log.i("Hub", "提示：" + text);
        Log.did("手机", "提示：" + text);
        main.post(new Runnable() {
            @Override public void run() {
                MainActivity a = ui;
                if (a != null) a.js("window.toast&&toast(" + org.json.JSONObject.quote(text) + "," + warn + ")");
                else Toast.makeText(app, text, Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override public void talkOver(int n, String why) { talker.over(n, why); }
    @Override public void book() { twin.book(); }
    @Override public void mind(JSONObject o) { twin.told(o); }

    @Override public void logs() {
        files.logs();
        MainActivity a = ui;
        if (a != null) a.js("window.__logs&&__logs()"); else toast("正在导出日志，完成后在手机的「下载」里");
    }

    @Override public void stopAll(String why) {
        if (talker.on()) { if (why.length() > 0) warn(why); else toast("车机停止了播放"); }
        hush();
    }

    @Override public void disconnected(String why) {
        singer.on(false);
        stopAll(why);
    }
}
