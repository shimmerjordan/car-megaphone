package com.car.talk;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;
import android.widget.Toast;

import com.car.talk.link.Again;
import com.car.talk.link.AppVersion;
import com.car.talk.link.Backdrop;
import com.car.talk.link.CarShop;
import com.car.talk.link.Log;
import com.car.talk.link.Mind;
import com.car.talk.link.Own;
import com.car.talk.link.Pack;
import com.car.talk.link.Tell;
import com.car.talk.link.Update;
import com.car.talk.link.VoiceShop;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 界面、悬浮球、方向盘键、场景音共用的中枢，整个进程只有一个。
 *
 * 界面（assets/ui）通过 call() 发请求、通过 live() 取实时音波。call() 跑在 WebView 的
 * JavaBridge 线程上，页面会等它返回，所以只有查状态这类立刻能回的才同步处理，
 * 要连车外、要解码的一律另起线程，做完再回调页面。
 *
 * 界面关掉以后这个对象还在：悬浮球和场景音照常工作。
 */
public class TalkHost {
    public static final String NAME = "CarTalkHost";
    private static final String TAG = "TalkHost";

    /** 车外音源格式：实车验证 wave 只稳出 8kHz；16kHz 文件虽报播放但车外无声 */
    public static final int RATE = 8000;
    /** 麦克风采集率 */
    public static final int PAGE_RATE = 16000;

    private static final String SAND = "sandbox", QNX = "qnx";

    private static volatile TalkHost I;

    static TalkHost get(Context c) {
        synchronized (TalkHost.class) {
            if (I == null) I = new TalkHost(c.getApplicationContext());
            return I;
        }
    }

    private final Context app;
    private final SharedPreferences sp;
    private final SoundLib lib;
    private final FactorySound factory;
    private final UploadServer uploader;
    private final RecShout rec;
    private final MusicEngine music;
    private final Howl howl;
    private final Update update;
    /** 界面的背景 */
    final Backdrop back;
    /** AI 助手 */
    private final Mind mind;
    /** 仪表盘，在另外的进程里 */
    final CockpitLink deck;
    private volatile BoardActivity ui;
    private volatile String mode = QNX;

    /** 要让用户看到的一句话；序号变了页面就弹出来 */
    private volatile int noticeSeq = 0;
    private volatile String noticeText = "";
    private volatile boolean noticeWarn;

    /** 地址 → 画好的二维码。地址不变就不重画 */
    private final java.util.Map<String, String> qrs = new java.util.concurrent.ConcurrentHashMap<String, String>();
    /** 第一个地址手机打不开，换到第几个了 */
    private int way;
    private volatile int callSeq = 0;
    private JSONArray chimeList;

    private TalkHost(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        CabinAudio.init(app, sp.getBoolean("cabin_fix", false));
        ChannelStore.init(app);
        UsbSpeaker.get(app);
        Tell.load(app);
        loadSettings();
        lib = new SoundLib(app);
        factory = new FactorySound(app, sp);
        Object dbl = sp.getAll().get("ball_dbl");
        if (dbl instanceof Boolean) {
            /* 1.2.26 存的是「双击播放」开关，放的是当时选中的音效；1.3.0 存音效编号；现在存声音的来处，行车语也能选 */
            String id = (Boolean) dbl ? sp.getString("sel", "") : "";
            sp.edit().putString("ball_dbl", lib.byId(id) == null ? "" : "lib:" + id).apply();
        } else if (dbl instanceof String && ((String) dbl).matches("s\\d+_\\d+")) {
            sp.edit().putString("ball_dbl", "lib:" + dbl).apply();
        }
        rec = RecShout.get(app);
        music = MusicEngine.get(app);
        UsbSpeaker.onChanged = new Runnable() { @Override public void run() { music.usbChanged(); repaint(); } };
        howl = Howl.get(app);
        uploader = new UploadServer(app, lib);
        update = new Update(app, "car", new Update.Ear() {
            @Override public void changed() { repaint(); }
            @Override public void got(File f) {
                if (f == null) { Again.soon(swap); return; }
                BoardActivity a = ui;
                if (a != null) a.evalJs("window.showUpdate && showUpdate()");
                if (!BoardActivity.isForeground()) notice("新版已下载，请在「设置 → 通用」里安装");
            }
        });
        update.clean();
        back = new Backdrop(app, "bg", false, true, new Backdrop.Ear() {
            @Override public void changed() { BoardActivity a = ui; if (a != null) a.applyTheme(); repaint(); }
            @Override public boolean busy() { return BallTalk.CURRENT != null || rec.recording() || howl.on(); }
            @Override public long calm() { return CockpitLink.get(app).calm(); }
        });
        deck = CockpitLink.get(app);
        deck.ear(new CockpitLink.Ear() {
            @Override public void changed() { BoardActivity a = ui; if (a != null) a.deckChanged(); repaint(); }
            @Override public void eye(String slot, String text) { BoardActivity a = ui; if (a != null) a.eyeSaid(slot, text); }
        });
        deck.boot(false, false);
        mind = new Mind(new File(app.getNoBackupFilesDir(), "mind.json"), PhoneLink.get(app).id(), new Mind.Ear() {
            @Override public void changed() { repaint(); }
            @Override public String facts() { return "用户正在用：车机端\n" + Brief.text(app); }
        });
        StreamDsp.PRIOR_DELAY = sp.getInt("aec_delay", 0);
        ExtPlayer.route = new ExtPlayer.Route() {
            @Override public boolean play(final ExtPlayer.Job j, ExtPlayer.Pcm src) throws IOException {
                if (!isSandbox()) {
                    if (UsbSpeaker.isUsbReady()) {
                        Howl.free();
                        ExtPlayer.get().other(j, Fuse.USB, src, Clip.MASTER, new ExtPlayer.Speaker() {
                            @Override public void play(byte[] pcm, final ExtPlayer.Hold on) {
                                UsbSpeaker.playOnce(pcm, Clip.MASTER, new LocalSpeaker.CancelCheck() {
                                    @Override public boolean isCancelled() { return !on.ok(); }
                                });
                            }
                        });
                        return true;
                    }
                    Howl.free();
                    return music.claims() && music.playOver(j, src.get(RATE));
                }
                byte[] pcm = src.get(Clip.MASTER);
                j.startAt = System.currentTimeMillis();
                j.sounding = true;
                LocalSpeaker.playOnce(pcm, Clip.MASTER, new LocalSpeaker.CancelCheck() {
                    @Override public boolean isCancelled() { return j.stop || (j.hold != null && !j.hold.ok()); }
                });
                return true;
            }
        };
        ChannelConfig.found = new Runnable() {
            @Override public void run() {
                ChannelStore.found(app);
                notice("车外喇叭已接通");
                standby();
                repaint();
            }
        };
        if (sp.getBoolean("upload_on", false)) uploader.start();
        Voices.get(app).ear = new Voices.Ear() {
            @Override public void changed() { repaint(); }
            @Override public void ready(String id) {
                try { useVoice(id); } catch (IOException e) { Log.w(TAG, "换不了音色: " + e); }
            }
        };
        findSounds();
        HardKeyBinderMonitor.early(app);
    }

    /** 刚拿到存储权限：音效和歌都重新找一遍 */
    void findFiles() {
        findSounds();
        if (music.lib.everScanned()) music.lib.scanAsync();
    }

    /** 从存储卡找回以前的音效；第一次用又什么都没找到，就放几个自带的，音效页别是空的 */
    private void findSounds() {
        new Thread(Log.safe("找音效", new Runnable() {
            @Override public void run() {
                Voices.get(app).unpack();
                lib.recover();
                if (!sp.contains("seeded")) {
                    sp.edit().putBoolean("seeded", true).apply();
                    try { if (lib.all().isEmpty()) addBuiltins(); }
                    catch (Exception e) { Log.w(TAG, "放自带音效失败: " + e); }
                }
                repaint();
            }
        }), "find-sounds").start();
    }

    /** 车在走：挂着前进挡、倒挡，或者有车速。不知道的不算 */
    boolean driving() {
        CarState c = Scenes.get(app).car();
        return c.kmh() > 5 || c.pace() > 5 || c.gear().equals("D") || c.gear().equals("R");
    }

    private volatile boolean staged;
    /** 大屏开着：网页透明，露出后面的画面；背景视频先停 */
    boolean staged() { return staged; }
    void staged(boolean on) {
        staged = on;
        back.seen(!on);
        BoardActivity a = ui;
        if (a != null) a.applyTheme();
    }

    /** 界面开着就让它马上重拉一次状态 */
    private void repaint() {
        BoardActivity a = ui;
        if (a != null) a.evalJs("window.refresh && refresh()");
    }

    // ---------------------------------------------------------------- 进程内其它部分用

    /** 声音只在车里放：开着演练模式，或者既没有原车外放通道也没有接通 USB 外接声卡 */
    static boolean isSandbox() {
        TalkHost h = I;
        boolean ready = ChannelConfig.ready() || UsbSpeaker.isUsbReady();
        return !ready || h != null && SAND.equals(h.mode);
    }

    /** 为什么声音只在车里放 */
    static String dry() {
        if (ChannelConfig.ready() || UsbSpeaker.isUsbReady()) return "演练中";
        return UsbSpeaker.isUsbEnabled() ? "未检测到 USB 声卡" : "车外喇叭还没适配";
    }
    /** 要到车外听的事现在做不了，为什么 */
    static String muted() {
        if (ChannelConfig.ready() || UsbSpeaker.isUsbReady()) return "正在演练，请先关闭演练模式";
        return UsbSpeaker.isUsbEnabled() ? "请先将 USB 声卡插到车机数据口" : "车外喇叭还没适配";
    }

    private int knocks;
    private long knockAt;
    /** 车外喇叭还没适配的车，隔一阵试着连一次，连上了就能用。已选 USB 通道时不再敲原车通道 */
    private void knock() {
        long now = SystemClock.elapsedRealtime();
        if (UsbSpeaker.isUsbEnabled() || ChannelConfig.ready() || ChannelConfig.needsAuth() || SAND.equals(mode) || knocks > 0 && now - knockAt < (knocks < 4 ? 40000 : 600000)) return;
        knocks++;
        knockAt = now;
        try { tryOutside(); } catch (IOException e) { Log.i(TAG, "车外喇叭还没适配，这次也没连上: " + e.getMessage()); }
    }
    /** 登录一次车外系统，连得上 {@link ChannelConfig#worked} 会记下来 */
    private static void tryOutside() throws IOException {
        QnxClient q = new QnxClient();
        try { q.connect(); } finally { q.close(); }
    }

    SoundLib lib() { return lib; }

    synchronized JSONArray chimes() {
        if (chimeList == null) chimeList = Chimes.list(app);
        return chimeList;
    }

    /** 有话要告诉用户：界面开着就在界面里提示，否则弹系统提示（悬浮球、方向盘键在后台用）；连着手机就也告诉手机 */
    void notice(String text) { tell(text, false); }

    /** 提醒一件要当心的事，不拦着。比一般的提示醒目，界面没开时在悬浮球旁边冒一个泡 */
    void warn(String text) {
        Log.i(TAG, "提醒：" + text);
        tell(text, true);
    }

    private void tell(final String text, boolean warn) {
        if (text == null || text.length() == 0) return;
        Log.did("软件", (warn ? "提醒：" : "提示：") + text);
        PhoneLink.get(app).note(text, warn);
        if (BoardActivity.isForeground()) {
            noticeText = text;
            noticeWarn = warn;
            noticeSeq++;
            return;
        }
        if (warn && FloatBallService.bubble(text)) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() { Toast.makeText(app, text, Toast.LENGTH_LONG).show(); }
        });
    }

    void attach(BoardActivity a) {
        ui = a;
        standby();
    }

    private final Object tick = new Object();
    private Thread keeper;
    private boolean again;

    /**
     * 待命：车外连接一直是热的，场景音一直在车外备着，这样按下去、锁车那一刻才能马上响。
     * 悬浮球服务在跑或者界面开着时每 45 秒查一遍；每次调用都会立刻再查一遍（比如刚亮屏）。
     */
    void standby() {
        synchronized (tick) {
            again = true;
            tick.notifyAll();
            if (keeper != null) return;
            keeper = new Thread(new Runnable() {
                @Override public void run() {
                    while (true) {
                        synchronized (tick) {
                            if (ui == null && !FloatBallService.alive()) { keeper = null; return; }
                            again = false;
                        }
                        knock();
                        if (!UsbSpeaker.isUsbEnabled() && !isSandbox() && !BallTalk.isLive() && !music.claims() && !howl.outside() && !ExtStream.using()) {
                            LiveTalk.warmup();
                            if (ExtPlayer.get().keepAlive()) Scenes.get(app).prepareAll();
                            if (PhoneLink.get(app).peer().length() > 0) music.warm();
                        }
                        synchronized (tick) {
                            try { if (!again) tick.wait(45000); } catch (InterruptedException ignore) { }
                        }
                    }
                }
            }, "standby");
            keeper.start();
        }
    }

    /** 刚开机：播放用的那条连接也先连上 */
    static void link() {
        if (isSandbox()) return;
        new Thread(new Runnable() { @Override public void run() { ExtPlayer.get().keepAlive(); } }, "boot-link").start();
    }

    void detach(BoardActivity a) {
        if (ui != a) return;
        ui = null;
        stopCabin();
        rec.stopPreview();
        if (!sp.getBoolean("upload_on", false)) uploader.stop();
    }

    // ---------------------------------------------------------------- 响太久

    private final Object eye = new Object();
    private int looks;
    private boolean looking;

    /**
     * 开始录、开始放的时候叫一声：看着连着响了多久，过了 10 秒提醒一次，不打断；都安静下来就不看了。
     * 先录后播的在录的时候就提醒，还来得及少说两句，播的时候不再说一遍。
     * 放歌唱歌不管，打开那个功能时已经说过；场景音在挑声音时提醒，见 {@link Scenes#set}。
     */
    void watch() {
        synchronized (eye) {
            looks++;
            if (looking) return;
            looking = true;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                TooLong said = new TooLong(), out = new TooLong();
                int seen = 0;
                for (long quiet = SystemClock.elapsedRealtime(); ; SystemClock.sleep(250)) {
                    long now = SystemClock.elapsedRealtime();
                    BallTalk t = BallTalk.CURRENT;
                    ExtPlayer.Job j = ExtPlayer.get().current();
                    boolean live = t != null && BallTalk.isLive(), taking = rec.state() == RecShout.RECORDING || live && t.deferred();
                    boolean rev = howl.outside(), sung = Sing.get(app).loud(), loud = howl.loud() || !music.claims() && (sung || live && t.speaking() || j != null && j.sounding && !j.told && j.kind != ExtPlayer.SCENE);
                    if (!isSandbox()) {
                        long most = UsbSpeaker.isUsbReady() ? Fuse.USB.most() : Fuse.CAR.most();
                        String why = most > 60000 ? "播放太久可能损伤车外喇叭" : "最多连续响 " + Fuse.span(most);
                        if (said.tick(taking, now)) warn("已说 10 秒。" + (most > 60000 ? "" : "车外") + why + "，建议分几次说");
                        if (out.tick(loud, now)) warn("已连续响 10 秒。" + why + "，建议停一会儿");
                    }
                    if (taking || live || j != null || rev || sung) quiet = now;
                    if (now - quiet < 3000) continue;
                    synchronized (eye) {
                        if (seen == looks) { looking = false; return; }
                        seen = looks;           // 刚才又有人叫，可能还没开始响，再看一会儿
                    }
                    quiet = now;
                }
            }
        }, "too-long").start();
    }

    // ---------------------------------------------------------------- 喊话

    /**
     * send 松手播出（默认，最响也最清楚）/ live 实时 / rec 录下来试听满意再播。
     * 实时喊话时车外的声音会传回车内麦克风，放大多了就是一串回音，所以天生没法开到最响。
     */
    String shoutMode() {
        String m = sp.getString("shout_mode", "send");
        return "live".equals(m) || "rec".equals(m) ? m : "send";
    }
    boolean recMode() { return "rec".equals(shoutMode()); }

    boolean talk(int kind, String src) {
        BallTalk.Listener l = new BallTalk.Listener() {
            @Override public void onTalkState(boolean on, String msg) { if (!on) tell(msg, Fuse.told(msg)); }
        };
        stopCabin();
        watch();
        return BallTalk.begin(app, l, kind, src, null, !"live".equals(shoutMode())) != null;
    }

    /** 关掉正在用的麦克风。是手机在说的，手机那边也停下来，不然它下一句又打开了 */
    void stopTalk() {
        BallTalk t = BallTalk.CURRENT;
        if (t == null || !"phone".equals(t.src())) { BallTalk.endCurrent(); return; }
        PhoneLink.get(app).pause("");
        BallTalk.dropCurrent();
    }

    /** 界面不在前面了。手指按着的那一下跟着界面一起没了，松手不会再来，就当松手了 */
    void away() {
        BallTalk t = BallTalk.CURRENT;
        if (BallTalk.isLive() && t != null && "page".equals(t.src()) && t.kind() == BallTalk.HOLD) {
            Log.i(TAG, "按着说的时候离开了界面，当作松手");
            BallTalk.endCurrent();
        }
        howl.away();
    }

    /** 车外要放声浪了：正在车外说的话、放的歌先停 */
    void clear() {
        if (BallTalk.isLive()) BallTalk.endCurrent();
        if (!music.claims()) return;
        music.pause();
        for (int i = 0; i < 150 && music.claims(); i++) SystemClock.sleep(20);
    }

    /** 车机自己的麦克风正在用 */
    boolean micBusy() {
        BallTalk t = BallTalk.CURRENT;
        return rec.state() == RecShout.RECORDING || BallTalk.isLive() && t != null && !"phone".equals(t.src());
    }

    /** 车外正在放歌，说的话要叠到歌上 */
    boolean songOn() { return music.claims(); }

    /** 手机说的话，车外已经响起来了 */
    boolean phoneOnAir() {
        BallTalk t = BallTalk.CURRENT;
        return BallTalk.isLive() && t != null && "phone".equals(t.src()) && !t.deferred() && t.isStarted();
    }

    /**
     * 手机当话筒，开始说。
     * @param kind hold 按住说 / open 常开着说 / sing 跟着歌唱
     * @return 没开成的原因；开成了返回空
     */
    String phoneTalk(String kind, boolean defer, PhoneMic mic, BallTalk.Listener l) {
        if (micBusy()) return "车里有人在说话";
        stopCabin();
        watch();
        final String[] why = new String[1];
        int k = "sing".equals(kind) ? BallTalk.SING : "open".equals(kind) ? BallTalk.LATCH : BallTalk.HOLD;
        final BallTalk.Listener real = l;
        final boolean[] up = new boolean[1];
        BallTalk t = BallTalk.begin(app, new BallTalk.Listener() {
            @Override public void onTalkState(boolean on, String msg) {
                if (up[0]) real.onTalkState(on, msg); else if (!on) why[0] = msg;
            }
        }, k, "phone", mic, defer);
        up[0] = true;
        return t != null ? null : why[0] == null ? "打开失败" : why[0];
    }

    /** 录音试听：开始录 */
    void record() throws Exception {
        rec.start();
        watch();
    }

    /** 把录好的那段播给车外 */
    JSONObject sendTake() {
        Clip c = rec.voice();
        if (c == null) return errObj("还没有录音");
        if (WavUtil.effectiveLiveLevel() <= 0) return errObj("喊话音量为 0，请先调大");
        rec.stopPreview();
        sendClip(c);
        return ok();
    }

    /** 播一段刚说的话 */
    void sendClip(Clip c) { sendClip(c, ExtPlayer.halts()); }
    /** @param halts 松手的时候喊停过几次。之后又喊停的，这一段就不播了 */
    void sendClip(Clip c, int halts) { playOnce(RecShout.shaped(c), "你说的话", true, halts); }

    /** @param told 太长的话，录的时候已经提醒过 */
    void playOnce(Clip c, String label, boolean told) { playOnce(c, label, told, ExtPlayer.halts()); }
    private void playOnce(Clip c, String label, boolean told, int halts) {
        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.SHOUT, "take", label);
        j.born = halts;
        j.told = told;
        j.busyWaitMs = 2500;
        j.outline = LiveMeter.outline(c.pcm, 120);
        start(j, src(c));
    }

    // ---------------------------------------------------------------- 行车语、音效

    /** 一段声音从哪里来。ref: say:行车语 / lib:音效库编号 / take:最近说过的 / chime:自带提示音 / default:场景的默认音 */
    Clip clipOf(String ref) {
        if (ref.startsWith("take:")) {
            Clip c = Takes.get(app).clip(ref.substring(5));
            return c == null ? null : RecShout.shaped(c);
        }
        if (ref.startsWith("say:")) return Phrases.clip(app, ref.substring(4));
        if (ref.startsWith("lib:")) return lib.clip(lib.byId(ref.substring(4)));
        if (ref.startsWith("chime:")) return Scenes.get(app).chime(ref.substring(6));
        if (ref.startsWith("default:")) return Scenes.get(app).standard(ref.substring(8));
        return null;
    }

    /** 声音已经不在了返回空 */
    String nameOf(String ref) {
        if (ref.startsWith("take:")) return "你说的话";
        if (ref.startsWith("say:")) {
            JSONObject o = Phrases.byId(app, ref.substring(4));
            return o == null ? "" : o.optString("name");
        }
        if (ref.startsWith("lib:")) {
            SoundLib.Sound s = lib.byId(ref.substring(4));
            return s == null ? "" : s.name;
        }
        JSONArray a = chimes();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && ref.equals("chime:" + o.optString("file"))) return o.optString("name");
        }
        return "";
    }

    /** 每一轮重新按现在的音量做，循环播放时调音量马上生效。说话声跟喊话音量走 */
    private static ExtPlayer.Pcm src(final Clip c) {
        return new ExtPlayer.Pcm() {
            @Override public int ms() { return c.ms(); }
            @Override public byte[] get(int rate) {
                return Render.out(c, c.voice ? WavUtil.effectiveLiveLevel() : WavUtil.effectiveSfxLevel(), rate);
            }
        };
    }

    JSONObject play(String ref, boolean loop) {
        Clip c = clipOf(ref);
        if (c == null) return errObj("这段声音不存在");
        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.CLIP, ref, nameOf(ref));
        j.rounds = loop ? 0 : 1;
        j.gapMs = 800;
        return playClip(j, c);
    }

    private JSONObject playClip(ExtPlayer.Job j, Clip c) {
        if ((c.voice ? WavUtil.effectiveLiveLevel() : WavUtil.effectiveSfxLevel()) <= 0) {
            return errObj((c.voice ? "喊话" : "音效") + "音量为 0，请先调大");
        }
        Morph.drop();
        /* 歌在放时叠到歌上，不用关麦；否则车外喇叭一次只能响一个 */
        if (BallTalk.isLive() && !music.claims()) BallTalk.endCurrent();
        j.busyWaitMs = 2500;
        start(j, src(c));
        return ok();
    }

    private void start(final ExtPlayer.Job j, final ExtPlayer.Pcm pcm) {
        stopCabin();
        watch();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    ExtPlayer.get().play(j, pcm);
                    if (j.over.length() > 0) warn(j.over);
                } catch (IOException e) { notice(plain(e, "和车外的连接断开了，请重试")); }
                catch (RuntimeException | OutOfMemoryError e) { Log.slip("在车外放声音", e); notice(e instanceof OutOfMemoryError ? "内存不够，放不了这段声音" : "没放出来，请再试一次"); }
            }
        }, "ext-play").start();
    }

    /** 停掉正在放的、排着队的音效、录音和场景音，车里车外都停；歌不受影响 */
    void stopSound() {
        ExtPlayer.Job j = ExtPlayer.get().current();
        Scenes.get(app).halt(j != null && j.kind == ExtPlayer.SCENE ? j.id : "");
        ExtPlayer.get().halt();
    }

    /** 车外立刻安静。松手播出时录到一半的也不播；手机那边的常开跟着关掉 */
    void stopAll() {
        BallTalk.dropCurrent();
        PhoneLink.get(app).pause("");
        stopSound();
        music.pause();
        Sing.get(app).stop("车机停止了播放");
        rec.stopPreview();
        stopCabin();
        AutoPlay.get(app).stop();
        howl.stop();
        if (howl.outside()) new Thread(new Runnable() { @Override public void run() { Howl.free(); } }, "howl-free").start();          // 车外的不等转速掉下来
    }

    /** 悬浮球双击：放指定的那一段 */
    void playQuick() { tap(sp.getString("ball_dbl", "")); }

    /** 悬浮球上的句子：点一下播，正在播的再点一下停 */
    void tap(String ref) {
        ExtPlayer.Job j = ExtPlayer.get().current();
        if (j != null && j.id.equals(ref)) { stopSound(); return; }
        JSONObject r = play(ref, false);
        if (!r.optBoolean("ok")) notice(r.optString("error"));
    }

    private final Often asked = new Often();

    /** 别的软件发广播来放：按名字找，自己的声音优先，再找行车语。没完没了地发，就先不理它 */
    void playNamed(String name) {
        String many = asked.ring("", Fuse.now());
        if (many.length() > 1) warn("其他软件触发车外播放太频繁。" + many + "，请检查它的设置");
        if (many.length() > 0) return;
        SoundLib.Sound s = lib.findByName(name);
        String ref = s == null ? "" : "lib:" + s.id;
        JSONArray a = Phrases.list(app);
        for (int i = 0; ref.length() == 0 && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (name.equals(o.optString("name")) || name.equals(o.optString("id"))) ref = "say:" + o.optString("id");
        }
        if (ref.length() == 0) { Log.w(TAG, "广播要放的「" + name + "」不存在"); return; }
        tap(ref);
    }

    // ---------------------------------------------------------------- 车里试听

    private volatile String cabinKey = "";
    private volatile int cabinSeq = 0;

    private void stopCabin() { cabinSeq++; cabinKey = ""; }
    /** 正在放的是这一段就停掉。@return 停了没有 */
    boolean uncabin(String key) {
        if (!key.equals(cabinKey)) return false;
        stopCabin();
        return true;
    }

    /** 在车里放一段；同一段再点一次就停 */
    void cabin(String key, final Clip c) {
        if (key.equals(cabinKey)) { stopCabin(); return; }
        final int seq = ++cabinSeq;
        cabinKey = key;
        new Thread(Log.safe("在车里试听", new Runnable() {
            @Override public void run() {
                try {
                    LocalSpeaker.playOnce(Render.cabin(c), c.rate, new LocalSpeaker.CancelCheck() {
                        @Override public boolean isCancelled() { return seq != cabinSeq; }
                    });
                } finally { if (seq == cabinSeq) cabinKey = ""; }
            }
        }), "cabin").start();
    }

    // ---------------------------------------------------------------- 页面入口

    /**
     * 实时音波。since = 上次拿到的序号。
     * 返回「序号|高度,高度,…|状态签名」；签名变了说明有东西开始或结束，页面再去拉完整状态。
     */
    @JavascriptInterface
    public String live(int since) {
        return LiveMeter.since(since) + "|" + sig() + "." + noticeSeq;
    }

    /** 状态签名：变了就说明有东西开始或结束 */
    String sig() {
        ExtPlayer.Job j = ExtPlayer.get().current();
        BallTalk t = BallTalk.CURRENT;
        int sig = (BallTalk.isLive() ? 1 : 0) | (t != null && t.isStarted() ? 2 : 0) | rec.state() << 2
                | (j == null ? 0 : j.sounding ? 32 : 16) | (music.playing() ? 64 : 0)
                | (cabinKey.length() > 0 ? 128 : 0) | (rec.previewing() ? 256 : 0) | (Scenes.get(app).speaking().length() > 0 ? 512 : 0) | (AutoPlay.get(app).title().length() > 0 ? 1024 : 0) | (howl.on() ? 2048 : 0) | (howl.outside() ? 4096 : 0) | (Morph.busy() ? 8192 : 0);
        return sig + "." + (j == null ? 0 : System.identityHashCode(j)) + "." + PhoneLink.get(app).sig() + "." + Takes.get(app).seq() + "." + Sing.get(app).sig();
    }

    /** 声浪的仪表每画一帧来问一次。@param gas 油门 @param brake 刹车，0~1000 */
    @JavascriptInterface
    public String rev(int gas, int brake) { return howl.touch(gas, brake); }

    /** 座舱的页面来拿新数据。after 是它已经有了的那一号，没有新的就是空的；绝不等座舱，见 {@link CockpitLink#pull} */
    @JavascriptInterface
    public String pull(double after) { return deck.pull((long) after); }

    /** 座舱的页面要哪几格摄像头，见 {@link EyeLayer#set} */
    @JavascriptInterface
    public void eyes(String json) {
        BoardActivity a = ui;
        try { if (a != null) a.eyes(new JSONArray(json)); } catch (org.json.JSONException e) { Log.w(TAG, "看不懂要哪几格摄像头: " + e); }
    }

    /** 手机调的接口：和页面用的是同一套，慢的也在这个线程里做完再返回 */
    JSONObject rpc(String path, JSONObject body) {
        inline.set(true);
        try { return new JSONObject(handle(path, body, 0)).getJSONObject("data"); }
        catch (Exception e) { return errObj(msg(e)); }
        finally { inline.remove(); }
    }
    private final ThreadLocal<Boolean> inline = new ThreadLocal<Boolean>();

    @JavascriptInterface
    public String call(String req) {
        try {
            JSONObject in = new JSONObject(req);
            JSONObject body = in.optJSONObject("body");
            return handle(in.optString("path", ""), body == null ? new JSONObject() : body, in.optInt("id", -1));
        } catch (Exception e) {
            Log.w(TAG, "call 失败: " + e);
            return sync(errObj(msg(e)));
        }
    }

    /** 定时来拉的不记，别的都记一笔，排查时好对时间。内容只记下面这几样：打的字、密码、文件路径都不写进去 */
    private static final java.util.List<String> POLL = java.util.Arrays.asList("/api/state", "/api/setup", "/api/scene", "/api/music", "/api/say", "/api/files", "/api/log", "/api/takes", "/api/bg", "/api/at", "/api/music/lyrics", "/api/stage", "/api/cockpit"),
            /* 打的字、密钥、位置都在里面，只记是哪一种操作；光是来看看的不记 */
            SHY = java.util.Arrays.asList("/api/mind", "/api/book", "/api/cars", "/api/auto", "/api/morph"),
            TELL = java.util.Arrays.asList("/api/settings", "/api/volume", "/api/play", "/api/stop", "/api/shout_mode", "/api/fx", "/api/hd", "/api/talk/start", "/api/talk/stop",
                    "/api/scene/set", "/api/scene/test", "/api/scene/learn", "/api/scene/trial", "/api/music/level", "/api/music/cut", "/api/music/way", "/api/music/key", "/api/sing", "/api/rev", "/api/update", "/api/wake", "/api/quit", "/api/report", "/api/voice");

    private void trace(String path, JSONObject b) {
        String op = b.optString("op"), more = TELL.contains(path) ? " " + b : "";
        if (POLL.contains(path) || "/api/update".equals(path) && (b.length() == 0 || op.equals("shown")) || path.matches("/api/(rev|voice)") && op.length() == 0) return;
        if (SHY.contains(path)) {
            if (op.length() == 0 || inline.get() != null && op.matches("facts|sync|merge")) return;
            more = " " + op;
        }
        if (!"/api/update".equals(path)) acted = SystemClock.elapsedRealtime();
        Log.i("点了", (inline.get() != null ? "手机上 " : "") + path.substring(5) + (more.length() > 400 ? more.substring(0, 400) + "…" : more));
        Log.did(inline.get() != null ? "手机" : "车机", path.substring(5) + (SHY.contains(path) ? more : Log.brief(b)));
    }

    private String handle(String path, final JSONObject b, int id) throws Exception {
        trace(path, b);
        switch (path) {
            case "/api/state": return sync(stateJson());
            case "/api/setup": return sync(setupJson());
            case "/api/log": Log.w(TAG, "页面: " + b.optString("msg")); return sync(ok());
            /* 引导里发现装到手机上了：打开手机端的下载地址 */
            case "/api/guide": app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(WEB)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return sync(ok());
            case "/api/at": Log.did("车机", Log.spot(b.optString("at"))); return sync(ok());

            /* ---- 喊话 ---- */
            case "/api/talk/start":
                if (!talk(b.optBoolean("sing") ? BallTalk.SING : b.optBoolean("latch") ? BallTalk.LATCH : BallTalk.HOLD, "page")) {
                    return sync(errObj(""));       // 原因已经由 notice 提示
                }
                return sync(ok());
            case "/api/talk/stop":
                if (b.optBoolean("drop")) BallTalk.dropCurrent(); else BallTalk.endCurrent();
                return sync(ok());
            case "/api/shout_mode":
                BallTalk.dropCurrent();
                sp.edit().putString("shout_mode", b.optString("mode")).apply();
                return sync(ok());
            case "/api/fx":
                WavUtil.voiceMode = Math.max(0, Math.min(4, b.optInt("mode", 0)));
                sp.edit().putInt("voice_mode", WavUtil.voiceMode).apply();
                return sync(ok());

            /* ---- 变声。存账号要连一次看看对不对，试听要等它换好 ---- */
            case "/api/morph": return b.optString("op").matches("save|hear") ? async(new Task() { @Override public JSONObject run() throws Exception { return Morph.get(app).call(b); } }, id) : sync(Morph.get(app).call(b));

            /* ---- 录音试听 ---- */
            case "/api/rec/start":
                stopCabin();
                record();
                return sync(ok());
            case "/api/rec/stop":
                return async(new Task() { @Override public JSONObject run() throws Exception { rec.stop(); return stateJson(); } }, id);
            case "/api/rec/discard": rec.discard(); return sync(ok());
            case "/api/rec/preview": stopCabin(); rec.togglePreview(); return sync(ok());
            case "/api/rec/send": return sync(sendTake());
            case "/api/rec/save": {
                Clip v = rec.voice();
                if (v == null) return sync(errObj("还没有录音"));
                return sync(added(lib.add(nameOr(b, "录音"), v)));
            }

            /* ---- 最近说过的 10 句 ---- */
            case "/api/takes": return sync(ok().put("list", Takes.get(app).json()));
            case "/api/takes/save": {
                Clip v = Takes.get(app).clip(b.optString("id"));
                if (v == null) return sync(errObj("这一句不存在"));
                SoundLib.Sound s = lib.add(nameOr(b, "录音"), v);
                Takes.get(app).saved(b.optString("id"), s.name);
                return sync(added(s));
            }
            case "/api/takes/drop": Takes.get(app).drop(b.optString("id")); return sync(ok());

            /* ---- 行车语、音效 ---- */
            /* who 只有 f、m：1.10.4 和更早的手机端只认这两个 */
            case "/api/say": return sync(ok().put("list", Phrases.list(app)).put("who", Voices.get(app).sex(Phrases.who)).put("voice", Voices.get(app).json()));
            case "/api/voice": return b.optString("op").equals("export") ? async(new Task() { @Override public JSONObject run() throws Exception { return exported(b.optString("what")); } }, id) : sync(voice(b));
            case "/api/play": return sync(play(b.optString("ref"), b.optBoolean("loop")));
            case "/api/stop":
                if (b.optBoolean("sound")) stopSound(); else stopAll();
                if (b.optBoolean("inside")) AutoPlay.get(app).stop();          // 手机上的停止：车里的电台也停
                return sync(ok());
            case "/api/volume": return sync(setVolume(b));
            case "/api/listen": {
                String ref = b.optString("ref");
                Clip p = "cabin-test".equals(ref) ? BuiltinSounds.scene("park") : clipOf(ref);
                if (p == null) return sync(errObj("声音读取失败"));
                cabin(ref, p);
                return sync(ok());
            }
            case "/api/sound/delete": {
                String gone = b.optString("id");
                lib.delete(gone);
                if (("lib:" + gone).equals(sp.getString("ball_dbl", ""))) sp.edit().putString("ball_dbl", "").apply();
                Scenes.get(app).forget(gone);
                FloatBallService.restyle();
                return sync(ok());
            }
            case "/api/sound/rename":
                lib.rename(b.optString("id"), b.optString("name"));
                FloatBallService.restyle();
                return sync(ok());
            case "/api/sound/builtins": return async(new Task() { @Override public JSONObject run() throws Exception { return addBuiltins(); } }, id);
            case "/api/tts": return async(new Task() { @Override public JSONObject run() throws Exception { return tts(b); } }, id);
            case "/api/files": return async(new Task() { @Override public JSONObject run() throws Exception { return b.optBoolean("pic") ? pictures() : files(); } }, id);
            case "/api/import": return async(new Task() {
                @Override public JSONObject run() throws Exception {
                    File f = new File(b.optString("path"));
                    if (!f.isFile()) return errObj("文件不存在，U 盘可能已拔出");
                    if (UploadServer.PACK.ok(f.getName())) return packed(f, "");
                    return added(lib.add(f.getName(), UploadServer.readFile(f)));
                }
            }, id);
            case "/api/phone": PhoneLink.get(app).op(b.optString("op"), b.optString("id")); return sync(ok());
            case "/api/upload":
                if (b.optBoolean("on", true)) uploader.start(); else uploader.stop();
                if (b.has("keep")) sp.edit().putBoolean("upload_on", b.optBoolean("keep")).apply();
                if (b.optBoolean("next")) way++;
                return sync(uploadJson());

            /* ---- 歌：在车里放，或者在车外放 ---- */
            case "/api/music":
                music.lib.look();
                if (musicOn()) music.warm();
                return sync(musicJson(b));
            case "/api/sing": {
                String why = Sing.get(app).op(b.optString("op"), b.optInt("v"), b.optString("id"));
                return sync(why == null ? ok() : errObj(why));
            }
            case "/api/music/scan": case "/api/music/play": case "/api/music/toggle": case "/api/music/step":
                if (path.endsWith("scan")) music.lib.scanAsync();
                else if (path.endsWith("play")) music.play(b.optString("id"));
                else if (path.endsWith("toggle")) music.toggle();
                else music.step(b.optInt("d", 1));
                return sync(ok());
            case "/api/music/seek": music.seek(b.optInt("ms")); return sync(ok());
            case "/api/music/level": hot(music.level(), b.optInt("v", WavUtil.VOLUME_DEFAULT)); music.setLevel(b.optInt("v", WavUtil.VOLUME_DEFAULT)); return sync(ok());
            case "/api/music/align": return sync(ok());          // 1.10.1 和更早的手机端还有，现在用不着了
            case "/api/music/again": music.again(); return sync(ok());
            case "/api/music/cut": music.cut(b.optBoolean("on")); return sync(ok());
            case "/api/music/way": music.way(b.optInt("v")); return sync(ok());
            case "/api/music/key": music.key(b.optInt("v")); return sync(ok());
            case "/api/music/lyrics": return sync(music.lyrics());
            case "/api/music/queue": {
                String why = music.queue(b.optString("op"), b.optString("id"));
                return sync(why == null ? ok() : errObj(why));
            }
            /* 声浪 */
            case "/api/rev": return sync(howl.call(b));
            /* 大屏：网页把哪一块让给画面，占窗口的几分之几 */
            case "/api/stage":
                if (b.optDouble("w", 0) > 0) Scenes.get(app).start();          // 开着车要收起画面，得听得到车的信号
                Stage.get().show(b.optDouble("x", 0), b.optDouble("y", 0), b.optDouble("w", 0), b.optDouble("h", 0)); return sync(ok());

            /* ---- 场景 ---- */
            case "/api/scene": return sync(sceneJson());
            case "/api/scene/set":
                Scenes.get(app).set(b);
                if (b.has("on")) applyBall();
                return sync(sceneJson());
            case "/api/scene/test": Scenes.get(app).test(b.optString("key")); return sync(ok());
            case "/api/scene/learn":
                if (!Scenes.get(app).debugging()) return sync(errObj(Scenes.DEBUG_OFF));
                if (b.optString("op").matches("ai|prompt|answer")) return async(new Task() { @Override public JSONObject run() throws Exception { return askSignal(b); } }, id);       // 要翻几万条变化
                Scenes.get(app).learn(b);
                return sync(sceneJson());
            case "/api/scene/trial":
                if (!Scenes.get(app).debugging() && (b.optBoolean("on") || b.has("mark"))) return sync(errObj(Scenes.DEBUG_OFF));
                Scenes.get(app).trial(b); return sync(sceneJson());
            case "/api/book":
                if (!Scenes.get(app).debugging() && b.optString("op").matches("mark|use")) return sync(errObj(Scenes.DEBUG_OFF));
                return sync(bookJson(b));

            /* ---- 自动播放。权限和重新安装要在车机屏幕上点 ---- */
            case "/api/auto": {
                String op = b.optString("op");
                if (op.matches("grant|again")) {
                    BoardActivity a = inline.get() != null ? null : ui;
                    if (a == null) return sync(errObj("请在车机上操作"));
                    if (op.equals("grant")) a.askPlace(); else a.again(false);
                    return sync(ok());
                }
                if (op.equals("keep")) return async(new Task() { @Override public JSONObject run() throws Exception { return keepApk(update.current()); } }, id);
                return op.matches("find|here") ? async(new Task() { @Override public JSONObject run() throws Exception { return AutoPlay.get(app).call(b); } }, id) : sync(AutoPlay.get(app).call(b));
            }

            /* ---- AI 助手 ---- */
            case "/api/mind": return b.optString("op").equals("look") ? async(new Task() { @Override public JSONObject run() throws Exception { return ok().put("text", mind.look(b.optString("acts"))); } }, id) : sync(mind(b));

            /* ---- 车型配置 ---- */
            case "/api/cars": return b.optString("op").matches("online|fetch|files") ? async(new Task() { @Override public JSONObject run() throws Exception { return cars(b); } }, id) : sync(cars(b));

            /* ---- 设置 ---- */
            case "/api/settings": return sync(settings(b));
            /* 开着的功能要哪些系统权限。skip = 这几项先不给，下次打开不再提 */
            case "/api/perms":
                if (b.has("skip")) sp.edit().putString("perm_skip", b.optString("skip")).apply();
                return sync(ok().put("list", Perms.list(app)).put("skip", sp.getString("perm_skip", "")));
            case "/api/permission":
                if (ui != null && b.has("id")) ui.ask(b.optString("id"));
                else if (ui != null && b.optBoolean("pedals")) ui.askPedals();
                else if (ui != null) ui.requestPermission();
                return sync(ok());
            case "/api/update": return b.optString("op").equals("keep") ? async(new Task() { @Override public JSONObject run() throws Exception { return keepApk(update.ready()); } }, id) : sync(update(b));
            case "/api/logs": PhoneLink.get(app).logs(); return sync(ok());
            case "/api/overlay/grant": return sync(grantOverlay());
            case "/api/channel/probe": return async(new Task() { @Override public JSONObject run() { return ChannelProbe.scan(app, null); } }, id);
            case "/api/channel/set": return sync(setChannel(b));
            case "/api/channel/reset":
                ChannelStore.reset(app);
                channelChanged();
                return sync(ok());
            case "/api/channel/test":
                if (UsbSpeaker.isUsbEnabled()) {
                    if (!UsbSpeaker.isUsbReady()) return sync(errObj("未检测到 USB 声卡，请插到车机 USB 数据口"));
                    return sync(playClip(new ExtPlayer.Job(ExtPlayer.CLIP, "test", "测试音"), BuiltinSounds.test()));
                }
                if (!ChannelConfig.ready()) return async(new Task() {          // 没适配过的：真去连一次，连不上就说原因
                    @Override public JSONObject run() throws Exception {
                        try { tryOutside(); } catch (IOException e) { return errObj(e.getMessage()); }
                        return playClip(new ExtPlayer.Job(ExtPlayer.CLIP, "test", "测试音"), BuiltinSounds.test());
                    }
                }, id);
                return sync(playClip(new ExtPlayer.Job(ExtPlayer.CLIP, "test", "测试音"), BuiltinSounds.test()));
            case "/api/usb": return sync(usbOp(b));
            case "/api/hd": return sync(hd(b));
            case "/api/wake": return sync(wake(b));
            case "/api/diag": return async(new Task() { @Override public JSONObject run() throws Exception { return Diag.run(app); } }, id);
            /* 上报问题：现打一包，连同哪里不对发给作者，换回编号 */
            case "/api/report": return async(new Task() {
                @Override public JSONObject run() throws Exception {
                    File report = LogPack.make(app, b.optString("what"));
                    try {
                        String no = Tell.send(report);
                        Log.i(TAG, "问题上报好了 " + no);
                        return ok().put("no", no);
                    } finally { report.delete(); }
                }
            }, id);
            case "/api/ball_pic": return async(new Task() {
                @Override public JSONObject run() throws Exception {
                    if (b.optString("path").length() == 0) BallPic.clear(app);
                    else BallPic.set(app, UploadServer.readFile(new File(b.optString("path"))));
                    return ok();
                }
            }, id);
            case "/api/bg": return sync(ok().put("bg", back.json()));
            case "/api/bg/list": return async(new Task() { @Override public JSONObject run() throws Exception { return backs(); } }, id);
            case "/api/bg/pick": return async(new Task() {
                @Override public JSONObject run() throws Exception {
                    File f = new File(b.optString("path"));
                    if (!f.isFile()) return errObj("文件不存在，U 盘可能已拔出");
                    return ok().put("bg", back.take(Uri.fromFile(f), f.getName()));
                }
            }, id);
            case "/api/bg/set": back.set(b); return sync(ok().put("bg", back.json()));
            case "/api/bg/clear": back.clear(b.optBoolean("own")); return sync(ok().put("bg", back.json()));
            /* 座舱的核心在别的进程，办事都要等它回话 */
            case "/api/cockpit": return async(new Task() { @Override public JSONObject run() throws Exception { return new JSONObject(deck.ask(b.toString())); } }, id);
            case "/api/deck": return b.optString("op").equals("apps") ? async(new Task() { @Override public JSONObject run() throws Exception { return ok().put("apps", AppList.list(app)); } }, id) : sync(deck(b));
            case "/api/reset": reset(); return sync(ok());
            case "/api/quit": return sync(Rescue.ask(app, b));
            case "/api/factory/restore": factory.restore(); return sync(ok());
            default: return sync(errObj("未知接口：" + path));
        }
    }

    // ---------------------------------------------------------------- 各接口的活

    private JSONObject added(SoundLib.Sound s) throws Exception {
        return ok().put("id", s.id).put("name", s.name);
    }

    private String nameOr(JSONObject b, String base) {
        String n = b.optString("name", "").trim();
        if (n.length() > 0) return n;
        for (int i = 1; ; i++) if (lib.findByName(base + " " + i) == null) return base + " " + i;
    }

    /** 音量超过这么多，提醒一次：功率太大可能伤喇叭 */
    static final int HOT = 8;
    void hot(int was, int now) {
        if (was <= HOT && now > HOT) warn("音量超过 " + HOT + "。功率过高，可能损伤车外喇叭");
    }

    private JSONObject setVolume(JSONObject b) {
        SharedPreferences.Editor e = sp.edit();
        hot(WavUtil.volumeLevel, b.optInt("talk", 0));
        hot(WavUtil.sfxVolumeLevel, b.optInt("sfx", 0));
        if (b.has("talk")) {
            WavUtil.volumeLevel = clamp(b.optInt("talk"), 0, 10);
            e.putInt("level", WavUtil.volumeLevel);
        }
        if (b.has("sfx")) {
            WavUtil.sfxVolumeLevel = clamp(b.optInt("sfx"), 0, 10);
            e.putInt("sfx_level", WavUtil.sfxVolumeLevel);
        }
        e.apply();
        return ok();
    }

    private JSONObject addBuiltins() throws Exception {
        int n = 0;
        for (java.util.Map.Entry<String, Clip> en : BuiltinSounds.all().entrySet()) {
            if (lib.findByName(en.getKey()) != null) continue;
            lib.add(en.getKey(), en.getValue());
            n++;
        }
        return ok().put("added", n);
    }

    // ---------------------------------------------------------------- 音色，导入、导出

    /**
     * op: 空 = 有哪些 / use 换成 id，还没有就先下 / get 下 id，all 是全部 / cancel 不下了 / drop 删掉 id
     *     export 把 what 存到 Download：一个音色的编号 / all 手上全部的音色 / mine 自己的行车语和音效。导入走 /api/import
     */
    private JSONObject voice(JSONObject b) throws Exception {
        Voices v = Voices.get(app);
        String id = b.optString("id");
        try {
            switch (b.optString("op")) {
                case "use": useVoice(id); break;
                case "get": v.fetch(id); break;
                case "cancel": v.cancel(); break;
                case "drop": v.drop(id); FloatBallService.restyle(); break;
            }
        } catch (IOException e) { return errObj(e.getMessage()); }
        return ok().put("voice", v.json());
    }

    /** 换上以后在车里说一句，听听像不像 */
    private void useVoice(String id) throws IOException {
        if (Voices.get(app).use(id)) return;
        FloatBallService.restyle();
        repaint();
        Clip c = Phrases.clip(app, "after_you");
        if (c == null || BallTalk.isLive() || rec.recording()) return;
        stopCabin();
        cabin("voice:" + id, c);
    }

    /** 收下一个音色包、声音包。@param use 收下以后换成这个音色，空 = 不换 */
    JSONObject packed(File f, String use) throws Exception {
        String text = Voices.get(app).take(f, lib);
        if (Voices.get(app).has(use)) useVoice(use); else repaint();
        return ok().put("text", text);
    }

    private JSONObject exported(String what) throws Exception {
        if (inline.get() != null) return errObj("手机上不能用这个功能");
        if (!granted(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)) return errObj("没有存储权限，无法存到 Download");
        return ok().put("file", Voices.get(app).give(what, lib, PhoneFiles.downloads()).getPath());
    }

    private String ttsText = "";
    private Clip ttsClip;

    private synchronized JSONObject tts(JSONObject b) throws Exception {
        String text = b.optString("text", "").trim(), act = b.optString("act", "play");
        if (!text.equals(ttsText) || ttsClip == null) {
            ttsClip = TtsHelper.say(app, text);
            ttsText = text;
        }
        if ("save".equals(act)) return added(lib.add(text.length() > 14 ? text.substring(0, 14) : text, ttsClip));
        if ("car".equals(act)) { cabin("tts", ttsClip); return ok(); }
        return playClip(new ExtPlayer.Job(ExtPlayer.CLIP, "tts", text), ttsClip);
    }

    /** 提前多久叫醒车外喇叭（见 Outside）。op: start 量一量 / stop 不量了 / set 自己定 */
    private JSONObject wake(JSONObject b) throws Exception {
        String op = b.optString("op");
        if ("start".equals(op)) {
            if (!granted(android.Manifest.permission.RECORD_AUDIO)) return errObj("没有麦克风权限");
            stopAll();
            String why = Tune.start(app, sp);
            if (why.length() > 0) return errObj(why);
        } else if ("stop".equals(op)) {
            Tune.cancel();
            stopSound();
        } else if ("set".equals(op)) {
            Outside.wakeMs = clamp(b.optInt("ms", 1000), 0, Outside.WAKE_MAX);
            sp.edit().putInt("wake_ms", Outside.wakeMs).remove("wake_said").apply();
            Tune.forget();
            standby();
        }
        return ok().put("wake", Tune.json(sp));
    }

    /**
     * 高清音质（48 kHz）：放一句试听，用户说听得到才打开。
     * way: 0 普通音质；1、2 是两种播放参数，不同的车外系统认的不一样。
     */
    private JSONObject hd(JSONObject b) {
        int way = clamp(b.optInt("way"), 0, 2);
        if (b.optBoolean("set")) {
            sp.edit().putInt("hd", way).apply();
            ExtPlayer.hdWay = way;
            standby();
            return ok();
        }
        if (isSandbox()) return errObj(muted());
        if (way > 0 && !ExtPlayer.get().canPull()) return errObj("车外系统不支持高清音质");
        Clip c = Phrases.clip(app, "demo");
        if (c == null) return errObj("试听声音读取失败");
        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.CLIP, "hd" + way, way == 0 ? "普通音质" : "高清音质");
        j.hdWay = way;
        return playClip(j, c);
    }

    // ---------------------------------------------------------------- 车型配置

    /**
     * 见 {@link Cars}。op: 空 = 有哪几份 / use 换成 id，软件自己重启 / drop 删掉 id
     * look 看看 text 里是什么 / add 收下 text，带 use 就顺便换上 / export 导出，名字是 name，带 save 就存到 Download
     * online 网上有哪些 / fetch 从网上取 id / files U 盘和 Download 里有哪些 / open 读 path，这两样手机上不能用
     */
    private JSONObject cars(JSONObject b) throws Exception {
        String op = b.optString("op"), id = b.optString("id");
        if (inline.get() != null && op.matches("files|open")) return errObj("手机上不能用这个功能");
        try {
            switch (op) {
                case "use": change(id); break;
                case "drop": Cars.drop(app, id); break;
                case "look": return seen(b.optString("text"));
                case "add":
                    id = Cars.add(app, b.optString("text"));
                    if (b.optBoolean("use")) change(id);
                    return ok().put("id", id);
                case "export": {
                    CarFile f = Cars.export(app, b.optString("name"), Scenes.get(app).car().learned());
                    String text = f.json().toString(1), name = "车型配置_" + f.name.replaceAll("[\\\\/:*?\"<>|\\s]+", " ").trim() + ".json";
                    if (!b.optBoolean("save")) return ok().put("text", text).put("name", name);
                    File dir = PhoneFiles.downloads(), to = new File(dir, name);
                    if (!granted(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) || !dir.isDirectory() && !dir.mkdirs()) return errObj("没有存储权限，无法存到 Download");
                    try (FileOutputStream o = new FileOutputStream(to)) { o.write(text.getBytes("UTF-8")); }
                    return ok().put("file", to.getPath());
                }
                case "online": return ok().put("list", CarShop.list(android.os.Build.MODEL));
                case "fetch": return seen(CarShop.get(id));
                case "open": return seen(Cars.text(new File(b.optString("path"))));
                case "files": {
                    JSONArray a = new JSONArray();
                    UploadServer.Want want = new UploadServer.Want() { @Override public boolean ok(String n) { return n.toLowerCase().endsWith(".json"); } };
                    UploadServer.scanUsb(3, a, want);
                    UploadServer.walk(PhoneFiles.downloads(), 0, 2, a, want);
                    return ok().put("list", a);
                }
            }
            return ok().put("cars", Cars.list(app));
        } catch (IOException e) { return errObj(e.getMessage()); }
    }
    private JSONObject seen(String text) throws Exception { return ok().put("car", Cars.look(app, text)).put("text", text); }

    /** 换一份配置。到处都拿着原来那份，重启最干净；等这句回答送到了再走 */
    private void change(String id) throws IOException {
        stopAll();
        Cars.use(app, id);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() { @Override public void run() { Again.now(swap); } }, 700);
    }

    // ---------------------------------------------------------------- AI 助手和信号记忆库

    /**
     * AI 助手。手机那边来的只认这几样：facts 问车机现在的情况 / sync 对一对两边的设置 / take 收下手机那份 / drop 手机那份删了。
     * 密钥只进不出：车机上的要给手机用，只能在车机屏幕上点（give）。
     */
    private JSONObject mind(JSONObject b) throws Exception {
        PhoneLink p = PhoneLink.get(app);
        String op = b.optString("op");
        if (inline.get() != null) {
            if (op.equals("facts")) return ok().put("text", Brief.text(app));
            boolean took = op.equals("take") && mind.take(b.getJSONObject("cfg"), b.optBoolean("force"));
            if (op.equals("drop")) mind.drop(b.optString("by"));
            if (!op.matches("sync|take|drop")) return errObj("请在车机上操作");
            p.meet(b.optJSONObject("card"), mind);
            return mind.card().put("took", took);
        }
        if (op.equals("give") && !p.give(mind)) return errObj("手机已断开，请连接后重试");
        return mind.handle(b).put("phone", p.twin(mind));
    }
    /** 设置改过没有，看这个数变没变 */
    long mindAt() { return mind.at(); }
    /** 检查结果里写的：连的哪里、哪个模型，没有密钥 */
    String mindAbout() { return mind.about(); }

    /** 没认准时请 AI 挑。ai 用车机上的 AI 问 / prompt 拿去问的话，手机用它自己的 AI 时来取 / answer 手机问来的回答 */
    private JSONObject askSignal(JSONObject b) throws Exception {
        final Scenes s = Scenes.get(app);
        if (!s.debugging()) return errObj(Scenes.DEBUG_OFF);
        String op = b.optString("op");
        if (op.equals("answer")) {
            s.asked(s.asking(), b.optString("text"), "");
            return sceneJson();
        }
        JSONArray q = s.question();
        if (q == null) return errObj("没有收到信号变化，无法分析。请重新识别，听到提示再操作");
        if (op.equals("prompt")) return ok().put("messages", q);
        final int no = s.asking();
        if (no < 0) return errObj(Scenes.DEBUG_OFF);
        String why = mind.once(q, new Mind.Then() {
            @Override public void on(String text, String bad) { s.asked(no, text, bad); }
        });
        if (why.length() > 0) s.asked(no, "", why);
        return sceneJson();
    }

    /** 记忆库，另外带上每一条叫什么 */
    private JSONObject bookJson(JSONObject b) throws Exception {
        JSONObject o = Scenes.get(app).book(b), names = new JSONObject();
        JSONArray a = o.getJSONArray("list");
        for (int i = 0; i < a.length(); i++) names.put(a.getJSONObject(i).getString("key"), SignalWatch.label(a.getJSONObject(i).getString("key")));
        return o.put("ok", true).put("labels", names);
    }

    /** U 盘和车机里能当悬浮球图片的 */
    private JSONObject pictures() throws Exception {
        JSONArray a = new JSONArray();
        File sd = android.os.Environment.getExternalStorageDirectory();
        for (String d : new String[]{"Download", "Pictures", "DCIM"}) UploadServer.walk(new File(sd, d), 0, 2, a, UploadServer.PICTURE);
        UploadServer.scanUsb(2, a, UploadServer.PICTURE);
        return ok().put("pics", a);
    }

    // ---------------------------------------------------------------- 背景

    private volatile String[] shelf = new String[0];
    private static final String DECK = Own.BASE.substring(0, Own.BASE.indexOf("assets/"));

    /** U 盘和车机里能当背景的图片、视频，新的在前。每个带一张小图，页面用到才去做 */
    private JSONObject backs() throws Exception {
        JSONArray a = new JSONArray();
        UploadServer.Want want = new UploadServer.Want() { @Override public boolean ok(String n) { return Backdrop.photo(n) || Backdrop.video(n); } };
        UploadServer.scanUsb(3, a, want);
        File sd = android.os.Environment.getExternalStorageDirectory();
        for (String d : new String[]{"Download", "Pictures", "DCIM", "Movies"}) UploadServer.walk(new File(sd, d), 0, 2, a, want);
        java.util.List<JSONObject> l = new java.util.ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) l.add(a.getJSONObject(i).put("at", new File(a.getJSONObject(i).getString("path")).lastModified()));
        java.util.Collections.sort(l, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("at"), x.optLong("at")); }
        });
        if (l.size() > 60) l = l.subList(0, 60);
        String[] s = new String[l.size()];
        a = new JSONArray();
        for (int i = 0; i < s.length; i++) {
            JSONObject o = l.get(i);
            s[i] = o.getString("path");
            a.put(o.put("vid", Backdrop.video(o.getString("name"))).put("thumb", Own.BASE + "shelf/" + i + "?" + o.optLong("at")));
        }
        shelf = s;
        return ok().put("list", a);
    }

    /** 页面要的图：背景的小图、挑背景时的缩略图。别的从安装包里取 */
    WebResourceResponse serve(String url, java.util.Map<String, String> head) {
        WebResourceResponse r = back.serve(url);
        if (r != null) return r;
        /* 座舱的页面嵌在这个界面里，它的网页和图片在网站最外面那一层，不在 assets/ 下 */
        if (url.startsWith(DECK) && !url.startsWith(Own.BASE)) {
            String path = Uri.parse(url).getPath();
            r = path.startsWith("/icon/") ? AppList.icon(app, path.substring(6)) : com.cockpitlab.car.Pages.front(app, path, head);
            return r == null ? Own.serve("") : r;
        }
        String at = Own.BASE + "shelf/";
        if (!url.startsWith(at)) return Own.serve(url);
        try {
            String f = shelf[Integer.parseInt(url.substring(at.length()).replaceFirst("[?#].*$", ""))];
            return new WebResourceResponse("image/jpeg", null, new java.io.ByteArrayInputStream(Backdrop.thumb(f)));
        } catch (Exception e) {
            Log.w(TAG, "缩略图做不出来: " + e);
            return Own.serve(at);
        }
    }

    // ---------------------------------------------------------------- 在线更新

    /** 正在传的文件有几个 */
    static final AtomicInteger moving = new AtomicInteger();
    /** 上一次点东西是什么时候 */
    private volatile long acted;
    /** 座舱要等到什么时候才能重启，空的是现在就行，null 是还没问过 */
    private volatile String hold;

    /** 换上新版要重启一下：等到没在说话、没在放、没在传，也没人正在点 */
    private final Again.Host swap = new Again.Host() {
        @Override public boolean busy() {
            return BallTalk.isLive() || rec.state() != RecShout.IDLE || ExtPlayer.get().current() != null || music.playing() || howl.on() || cabinKey.length() > 0 || Morph.busy()
                    || Scenes.get(app).speaking().length() > 0 || AutoPlay.get(app).title().length() > 0 || moving.get() > 0 || mind.busy() || Sing.get(app).count() > 0 || SystemClock.elapsedRealtime() - acted < 4000 || held();
        }
        /** 仪表正投着、车在走：换版本会黑一下，等停好再换。座舱要隔着进程问，先问着，下次来看答案 */
        private volatile boolean asking;
        private boolean held() {
            if (!deck.up()) { hold = null; return false; }
            if (hold == null) hold = "过几秒";
            if (!asking) {
                asking = true;
                new Thread(new Runnable() { @Override public void run() { hold = deck.hold(); asking = false; } }, "cockpit-hold").start();
            }
            return hold.length() > 0;
        }
        @Override public void before() { deck.swap(); }
        @Override public Activity ui() { return BoardActivity.isForeground() ? ui : null; }
    };

    /**
     * op: check 查一次 / go 更新，big = 要带全部音色的 / cancel 不下了 / later 忽略 / skip 忽略此版本 / now 不等了，马上换 / install 走系统安装器 /
     *     moved 请换新安装包的提示看过了 / shown 界面画出来了 / 空 = 只看现在的情况
     */
    private JSONObject update(JSONObject b) throws Exception {
        switch (b.optString("op")) {
            case "check": update.check(); break;
            case "go":
                if (b.has("big")) update.want(b.optBoolean("big"));
                update.go();
                break;
            case "cancel": update.cancel(); break;
            case "later": update.later(); break;
            case "skip": update.skip(); break;
            case "moved": update.moved(); break;
            case "again": case "reload": {
                BoardActivity a = inline.get() != null ? null : ui;
                if (a == null) return errObj("请在车机上操作");
                a.again("reload".equals(b.optString("op")));
                break;
            }
            case "shown": {
                String s = update.shown(), m = Cars.mended();
                notice(s + (s.length() > 0 && m.length() > 0 ? "，" : "") + m);
                break;
            }
            case "now":
                stopAll();
                for (int i = 0; i < 150 && ExtStream.using(); i++) SystemClock.sleep(20);          // 等车外停干净，不留下占着喇叭的
                Again.now(swap);
                break;
            case "install": {
                BoardActivity a = ui;
                if (a == null) return errObj("请先打开「鸣野」");
                a.install(false);
            }
        }
        return ok().put("up", upJson());
    }
    private JSONObject upJson() throws Exception { return update.json(AppVersion.NAME).put("hold", hold == null ? "" : hold); }

    Update update() { return update; }

    /** 车机锁了「未知来源」的，把安装包放进 Download，用沙发管家之类的去装 */
    /** 安装包存到 Download，车机不让这个软件安装时，用别的软件装 */
    private JSONObject keepApk(File f) throws Exception {
        if (f == null) return errObj("安装包未下载完成");
        File dir = PhoneFiles.downloads(), to = new File(dir, f.getName());
        if (!granted(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) || !dir.isDirectory() && !dir.mkdirs()) return errObj("没有存储权限，无法存到 Download");
        try (InputStream in = new FileInputStream(f); FileOutputStream o = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
        return ok().put("file", to.getPath());
    }

    /**
     * 手机传来了新版：核对好，闲下来就自己换上。
     * @return name 哪一版；tap = 这一版自己换不了，会翻到更新那一页，等人点安装
     */
    JSONObject gotUpdate(File part) throws Exception {
        String v = update.take(part);
        boolean tap = update.tap();
        if (BoardActivity.isForeground()) notice("已收到手机传来的新版 " + AppVersion.show(v));
        update.go();
        return ok().put("name", v).put("tap", tap);
    }

    /** 恢复默认设置时要留着的：识别好的信号，和量出来的、记下来的这些，都不是用户调的 */
    static java.util.Set<String> kept() {
        java.util.Set<String> keep = new java.util.HashSet<String>(CarState.kept());
        java.util.Collections.addAll(keep, "cockpit", "cockpit_read", "cockpit_read_at", "cockpit_swap", "cockpit_side", "seeded", "adopted", "vol_v2_migrated", "scene_v2", "scene_v3", "scene_v4", "scene_v5", "lock_turned", "log_heard", "log_prnd", "saw_off", "boot_seen", "low_seen",
                "music_last", "music_lag_auto", "music_lag_phone", "music_lead_extra", "aec_delay", "factory_back", "mic_voice", "wake_ms", "wake_hiss", "wake_said", "vol_6", "vol_7", "guided", "noticed", "lettered", "flow_ok", "sing_room", "rev_room", "voices_from");
        java.util.Collections.addAll(keep, Cars.KEYS);
        java.util.Collections.addAll(keep, ChannelStore.KEYS);
        return keep;
    }

    /** 回到刚装好的样子。录音、音效、歌、配对过的手机、识别好的信号、AI 的设置、连接参数都不动 */
    private void reset() {
        stopAll();
        java.util.Set<String> keep = kept();
        SharedPreferences.Editor e = sp.edit();
        for (String k : sp.getAll().keySet()) if (!keep.contains(k)) e.remove(k);
        e.commit();
        loadSettings();
        Morph.get(app).reset();
        BallPic.clear(app);
        back.clear(true);
        music.setLevel(WavUtil.VOLUME_DEFAULT);
        music.load();
        Sing.get(app).load();
        howl.load();
        HardKeyBinderMonitor.stop();
        Scenes.get(app).defaults();
        AutoPlay.get(app).reload();
        PhoneLink.get(app).sync();
        applyBall();
        FloatBallService.restyle();
        BoardActivity a = ui;
        if (a != null) a.applyTheme();
    }

    /** U 盘和车机里能导入的：音频，音色包、声音包。qr 是音色包在网上的地址 */
    private JSONObject files() throws Exception {
        JSONObject o = ok();
        o.put("usb", UploadServer.scanUsb(3));
        o.put("local", UploadServer.scanLocalAudio());
        return o.put("packs", packs()).put("qr", qr(VoiceShop.PAGE));
    }

    /** U 盘和 Download 里的音色包、声音包。别的 zip 不列 */
    private static JSONArray packs() throws Exception {
        JSONArray a = new JSONArray(), r = new JSONArray();
        UploadServer.scanUsb(2, a, UploadServer.PACK);
        UploadServer.walk(PhoneFiles.downloads(), 0, 1, a, UploadServer.PACK);
        for (int i = 0; i < a.length() && i < 200; i++) {
            JSONObject o = a.getJSONObject(i);
            String text = Pack.look(new File(o.getString("path"))).text();
            if (text.length() > 0) r.put(o.put("text", text));
        }
        return r;
    }

    /** 歌在车外放，不然在车里放，只响一边。长时间放可能损坏车外喇叭，所以默认在车里，用户看过提醒、确认了才换 */
    boolean musicOn() { return sp.getBoolean("music_on", false); }

    /** 原车喇叭的上限能选哪几档，秒：连续响、10 分钟内累计响（0 = 不限）。头一档是默认的，换成别的要用户看过风险、确认了才行 */
    private static final List<Integer> MOSTS = java.util.Arrays.asList(30, 60, 120, 300, 1800), SUMS = java.util.Arrays.asList(180, 300, 480, 0);
    private static boolean raised(JSONObject b, String key, List<Integer> l) { return b.has(key) && b.optInt(key, -1) != l.get(0); }

    /** 照设置里的上限来 */
    private void limits() {
        int most = sp.getInt("out_most", MOSTS.get(0)), sum = sp.getInt("out_sum", SUMS.get(0));
        Fuse.CAR.limit((MOSTS.contains(most) ? most : MOSTS.get(0)) * 1000L, (SUMS.contains(sum) ? sum : SUMS.get(0)) * 1000L);
    }

    /** 原车喇叭的上限，秒。loop 是现在用的那个喇叭最多连着响多久；usb = 用的是 USB 声卡，不归这两项管 */
    private static JSONObject guard() throws Exception {
        return new JSONObject().put("most", Fuse.CAR.most() / 1000).put("sum", Fuse.CAR.sum() / 1000).put("mosts", new JSONArray(MOSTS)).put("sums", new JSONArray(SUMS))
                .put("loop", UsbSpeaker.fuse().loop() / 1000).put("usb", UsbSpeaker.isUsbReady());
    }

    private JSONObject settings(JSONObject b) throws Exception {
        if (b.optBoolean("music_on") && !b.optBoolean("sure")) return errObj("放歌和唱歌可能损坏车外喇叭，需要确认后打开");
        if ((raised(b, "out_most", MOSTS) || raised(b, "out_sum", SUMS)) && !b.optBoolean("sure")) return errObj("调高上限可能损坏车外喇叭，需要确认后修改");
        if (b.has("out_most") && !MOSTS.contains(b.optInt("out_most", -1)) || b.has("out_sum") && !SUMS.contains(b.optInt("out_sum", -1))) return errObj("没有这一档");
        if (b.has("loud")) return errObj("响度已经合并到音量里，直接调音量就行");          // 1.9.1 和更早的手机端还有这一项
        if (b.has("debug")) Scenes.get(app).debug(b.optBoolean("debug"));
        if (b.has("cabin_fix")) {
            CabinAudio.init(app, b.optBoolean("cabin_fix"));
            if (howl.on() && !howl.outside()) howl.reopen();
        }
        SharedPreferences.Editor e = sp.edit();
        String[] flags = {"autostart", "nr", "vb", "phone", "cabin_fix", "ext_play", "guided", "said_rev", "said_song"};          // said_…：换到车外前的提醒，选了不再提示
        for (String f : flags) if (b.has(f)) e.putBoolean(f, b.optBoolean(f));
        if (b.optBoolean("noticed")) e.putInt("noticed", AppVersion.CODE);          // 使用声明看过了。记的是哪一版，更新以后再看一次
        String[] texts = {"theme", "ball_sz", "ball_tap", "ball_dbl", "ball_form", "quick", "lettered"};          // lettered：作者的话看过哪一封
        for (String t : texts) if (b.has(t)) e.putString(t, b.optString(t));
        /* 首页的卡片怎么摆（home.js），空的 = 默认布局。只存不看，读的时候页面自己会核对 */
        if (b.has("home")) { if (b.optString("home").length() > 0 && b.optString("home").length() < 4000) e.putString("home", b.optString("home")); else e.remove("home"); }
        if (b.has("say_who")) Voices.get(app).use(Voices.get(app).sure(b.optString("say_who")));
        if (b.has("ball")) e.putBoolean("ball", b.optBoolean("ball"));
        if (b.has("ball_op")) e.putInt("ball_op", clamp(b.optInt("ball_op"), 3, 10));
        if (b.has("mode")) {
            mode = SAND.equals(b.optString("mode")) ? SAND : QNX;
            e.putString("mode", mode);
            stopAll();
        }
        if (b.has("music_on")) e.putBoolean("music_on", b.optBoolean("music_on"));
        for (String k : new String[]{"out_most", "out_sum"}) if (b.has(k)) e.putInt(k, b.optInt(k));
        if (b.has("vrkey")) {
            boolean on = b.optBoolean("vrkey");
            e.putBoolean(VrKeyReceiver.PREF_KEY, on);
            /* 直接接按键服务（不碰 ADB、不弹授权），接不上才回退到老办法 */
            if (on) HardKeyBinderMonitor.start(app);
            else { BallTalk.endCurrent(); HardKeyBinderMonitor.stop(); }
        }
        e.commit();
        if (b.has("out_most") || b.has("out_sum")) limits();
        if (b.has("music_on")) { music.moved(); if (musicOn()) music.warm(); }
        if (b.has("phone")) PhoneLink.get(app).sync();
        if (b.has("ball") || b.has("phone") || b.has("vrkey")) applyBall();
        FloatBallService.restyle();
        BoardActivity a = ui;
        if (b.has("theme") && a != null) a.applyTheme();
        if (b.has("deck_side") && deck.on()) lookAt(b.optBoolean("deck_side"));
        return ok();
    }

    private JSONObject setChannel(JSONObject b) {
        ChannelStore.save(app, b.optString("host", ChannelConfig.host()), b.optInt("port", ChannelConfig.port()),
                b.optString("user", ChannelConfig.user()), b.has("pass") ? b.optString("pass") : ChannelConfig.pass(),
                b.optString("device", ChannelConfig.device()), b.optInt("frag", ChannelConfig.frag()), b.optString("share_dir", ChannelConfig.shareDir()));
        channelChanged();
        return ok();
    }

    /** USB 外接声卡通道：op = mode 切换原车/USB，pick 选设备，test 播测试音，空 = 刷新设备列表 */
    private JSONObject usbOp(JSONObject b) throws Exception {
        UsbSpeaker u = UsbSpeaker.get(app);
        String op = b.optString("op");
        if ("mode".equals(op)) {
            u.setEnabled(b.optBoolean("on"));
            channelChanged();
        } else if ("pick".equals(op)) {
            u.setPicked(b.optString("id"));
            stopAll();
        } else if ("test".equals(op)) {
            final android.media.AudioDeviceInfo dev = u.device();
            if (dev == null) return errObj("未检测到 USB 声卡，请插到车机 USB 数据口");
            if (SAND.equals(mode)) return errObj("正在演练，请先关闭演练模式");
            stopCabin();
            final int seq = cabinSeq;
            new Thread(Log.safe("试 USB 声卡", new Runnable() {
                @Override public void run() {
                    Clip c = BuiltinSounds.test();
                    UsbSpeaker.playOnDevice(dev, Render.out(c, WavUtil.effectiveSfxLevel(), Clip.MASTER), Clip.MASTER, new LocalSpeaker.CancelCheck() {
                        @Override public boolean isCancelled() { return seq != cabinSeq || SAND.equals(mode); }
                    });
                }
            }), "usb-test").start();
        }
        return ok().put("usb", u.json());
    }

    private void channelChanged() {
        stopAll();
        knocks = 0;          // 换了地址，马上试一次
        ExtPlayer.get().reset();
        music.channelChanged();
        standby();
    }

    // ---------------------------------------------------------------- 状态

    /** 每一两秒拉一次，只放当前页面要用的 */
    private JSONObject stateJson() throws Exception {
        JSONObject o = ok();
        BallTalk t = BallTalk.CURRENT;
        boolean on = BallTalk.isLive();
        o.put("talk", new JSONObject().put("on", on)
                .put("kind", !on || t == null ? "" : t.kind() == BallTalk.SING ? "sing" : t.kind() == BallTalk.LATCH ? "latch" : "hold")
                .put("src", on && t != null ? t.src() : "")
                .put("started", on && t != null && t.isStarted())
                .put("deferred", on && t != null && t.deferred())
                .put("leaky", on && t != null && t.leaky())
                .put("ms", on && t != null ? t.elapsedMs() : 0));
        o.put("shout_mode", shoutMode());
        o.put("rec", rec.json());
        o.put("fx", WavUtil.voiceMode).put("morph", Morph.get(app).brief());

        ExtPlayer.Job j = ExtPlayer.get().current();
        o.put("now", j == null ? JSONObject.NULL : new JSONObject()
                .put("kind", j.kind == ExtPlayer.CLIP ? "clip" : j.kind == ExtPlayer.SHOUT ? "take" : "scene")
                .put("id", j.id).put("label", j.label).put("sounding", j.sounding).put("loop", j.rounds == 0)
                .put("round", j.round).put("dur", j.durMs)
                .put("ms", j.sounding ? Math.max(0, System.currentTimeMillis() - j.startAt) : 0)
                .put("outline", j.outline == null ? null : new JSONArray(j.outline)));
        o.put("cabin", cabinKey);
        String in = Scenes.get(app).speaking();
        o.put("inside", in.length() == 0 ? AutoPlay.get(app).title() : Scenes.name(in));
        JSONObject u = update.json(AppVersion.NAME);
        o.put("news", u.optBoolean("skip") || u.optBoolean("fell") ? "" : u.optString("ver")).put("ask", u.optBoolean("ask")).put("move", u.optBoolean("move") && !driving());
        o.put("debug", Scenes.get(app).debugging());
        o.put("song", music.playing()).put("music", musicOn()).put("sing", true).put("ktv", true).put("mics", Sing.get(app).count()).put("ai", mind.on());
        o.put("guard", guard());
        o.put("rev", new JSONObject().put("on", howl.on()).put("out", howl.outside()).put("follow", howl.follow()).put("name", howl.title()));
        o.put("vol", new JSONObject().put("talk", WavUtil.volumeLevel).put("sfx", WavUtil.sfxVolumeLevel).put("scene", Scenes.get(app).level()));

        JSONArray a = new JSONArray();
        for (SoundLib.Sound s : lib.all()) {
            a.put(new JSONObject().put("id", s.id).put("name", s.name).put("voice", s.voice()).put("dur", Math.round(s.dur * 1000))
                    .put("wave", s.wave == null ? new JSONArray() : s.wave));
        }
        o.put("sounds", a);
        o.put("quick", quick()).put("say", Voices.get(app).mark());
        o.put("home", sp.getString("home", ""));
        o.put("noticed", sp.getInt("noticed", 0) >= AppVersion.CODE).put("guided", sp.getBoolean("guided", false)).put("wrong", onPhone())
                .put("lettered", sp.getString("lettered", "")).put("beta", AppVersion.BETA).put("moving", driving())
                .put("said", new JSONObject().put("rev", sp.getBoolean("said_rev", false)).put("song", sp.getBoolean("said_song", false)));
        o.put("takes", Takes.get(app).size());
        o.put("bg", back.brief());
        o.put("phone", PhoneLink.get(app).json());
        o.put("deck", deckJson());
        o.put("notice", new JSONObject().put("seq", noticeSeq).put("text", noticeText).put("warn", noticeWarn));
        o.put("mic", granted(android.Manifest.permission.RECORD_AUDIO));
        o.put("store", granted(android.Manifest.permission.READ_EXTERNAL_STORAGE));
        boolean usbOn = UsbSpeaker.isUsbEnabled(), usbOk = UsbSpeaker.isUsbReady();
        o.put("sandbox", isSandbox()).put("noext", !ChannelConfig.ready() && !usbOk)
                .put("linkReason", usbOn && !usbOk ? "未检测到 USB 声卡" : ChannelConfig.hint());
        o.put("link", usbOk ? "ok" : usbOn ? "未检测到 USB 声卡" : ExtPlayer.linkState);
        o.put("theme", sp.getString("theme", "auto"));
        o.put("dark", dark());
        return o;
    }

    /** 这台是手机，不是车机：屏幕窄，能打电话 */
    private boolean onPhone() {
        return app.getResources().getConfiguration().smallestScreenWidthDp < 500 && app.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY);
    }

    /** 首页的常用句，用户自己挑、自己排 */
    private static final String QUICK = "say:thanks,say:sorry,say:after_you,say:excuse,say:beam,say:light,say:move,say:reverse";

    JSONArray quick() throws Exception {
        JSONArray a = new JSONArray();
        for (String ref : sp.getString("quick", QUICK).split(",")) {
            String n = nameOf(ref);
            if (n.length() == 0) continue;
            JSONObject p = ref.startsWith("say:") ? Phrases.byId(app, ref.substring(4)) : null;
            a.put(new JSONObject().put("ref", ref).put("name", n).put("text", p != null ? p.optString("text") : ref.startsWith("lib:v") ? "我的" : ref.startsWith("chime:") ? "提示音" : "音效"));
        }
        return a;
    }

    private JSONObject musicJson(JSONObject b) throws Exception {
        JSONObject o = ok().put("play", music.json());
        o.put("scanned", music.lib.everScanned()).put("sing", Sing.get(app).json()).put("stage", Stage.get().json());
        // 两次轮询之间可能已经找完，按上次收到歌单的版本补发。旧版手机只认 list。
        long seq = music.lib.scanSeq();
        o.put("scanSeq", seq);
        if (b.optBoolean("list", true) || b.optLong("scanSeq", seq) != seq) o.put("list", music.lib.json());
        return o;
    }

    private JSONObject sceneJson() throws Exception {
        return ok().put("scene", Scenes.get(app).json()).put("chimes", chimes());
    }

    /** 设置页用的，只在打开设置页时拉 */
    private JSONObject setupJson() throws Exception {
        JSONObject o = ok();
        o.put("version", AppVersion.TEXT);
        o.put("tell", Tell.on());
        CarFile f0 = Cars.now(app);
        o.put("model", new JSONObject().put("id", f0.id).put("name", f0.name).put("short", f0.brief).put("wheel", f0.wheel > 0));
        o.put("up", upJson());
        o.put("ball", new JSONObject().put("on", sp.getBoolean("ball", true))
                .put("showing", FloatBallService.running).put("allowed", FloatBallService.canDraw(app))
                .put("size", sp.getString("ball_sz", "m")).put("tap", sp.getString("ball_tap", "open"))
                .put("dbl", sp.getString("ball_dbl", "")).put("dbl_name", nameOf(sp.getString("ball_dbl", "")))
                .put("form", sp.getString("ball_form", "one")).put("op", sp.getInt("ball_op", 10)).put("pic", BallPic.dataUrl(app)));
        o.put("phone", PhoneLink.get(app).json().put("list", PhoneLink.get(app).list()));
        o.put("ext_play", sp.getBoolean("ext_play", false));
        o.put("debug", Scenes.get(app).debugging()).put("cabin_fix", CabinAudio.compatible());
        o.put("autostart", sp.getBoolean("autostart", false));
        o.put("nr", sp.getBoolean("nr", false));
        o.put("vb", sp.getBoolean("vb", false));
        o.put("auto", true);                            // 手机看它知道这一版有没有自动播放
        o.put("loud", 1).put("vol_one", true);          // 响度没有了。loud 留给老的手机端，不给它会显示 undefined
        o.put("hd", new JSONObject().put("way", ExtPlayer.hdWay).put("can", ExtPlayer.get().canPull()));
        o.put("wake", Tune.json(sp));
        o.put("vrkey", sp.getBoolean(VrKeyReceiver.PREF_KEY, false));
        o.put("vrkey_link", HardKeyBinderMonitor.status());
        o.put("iccoa", Iccoa.isEnabled(app));
        o.put("channel", ChannelStore.toJson());
        o.put("usb", UsbSpeaker.get(app).json());
        o.put("upload", uploadJson());
        o.put("car", new JSONObject().put("gear", Scenes.get(app).car().gear()).put("kmh", Scenes.get(app).car().kmh()));
        JSONObject f = factory.state();
        if (f != null) o.put("factory", f);
        return o;
    }

    /** 手机端安装包在网上的地址，和车机是同一版 */
    private static final String WEB = Update.page("phone", AppVersion.NAME);

    /**
     * 手机传文件、装手机端：url 是网页的地址，qr 打开网页，get 打开网页并且马上下载手机端，web 从 GitHub 下载。
     * 车机有好几个地址时 ways 大于 1，可以换着试。
     */
    private JSONObject uploadJson() throws Exception {
        boolean on = uploader.isRunning();
        List<String> ips = on ? UploadServer.ips(app) : new ArrayList<String>();
        String url = ips.isEmpty() ? "" : "http://" + ips.get(way % ips.size()) + ":" + UploadServer.PORT;
        return ok().put("on", on).put("url", url).put("ways", ips.size()).put("qr", qr(url)).put("get", url.length() == 0 ? "" : qr(url + "/get")).put("web", on ? qr(WEB) : "").put("ver", AppVersion.TEXT)
                .put("keep", sp.getBoolean("upload_on", false)).put("got", uploader.got()).put("last", uploader.last());
    }

    /** 二维码转成 data URL 直接给页面：车机 WebView 是 Chromium 66，也不能引外网 CDN，原生这边反正有编码器 */
    private String qr(String text) {
        if (text.length() == 0) return "";
        String s = qrs.get(text);
        if (s != null) return s;
        byte[] png = UploadServer.qrPng(text, 8);
        if (png == null) return "";
        qrs.put(text, s = "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP));
        return s;
    }

    private boolean granted(String perm) {
        return app.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    // ---------------------------------------------------------------- 仪表盘

    /** 下次打开界面，先到喊话那一边 */
    void talkFirst() { sp.edit().putBoolean("cockpit_side", false).apply(); }
    /** 在手机上换车机显示哪一边。车机正开着别的软件时不跳出来挡住它，下次打开鸣野就是这一边 */
    private void lookAt(boolean cockpit) {
        sp.edit().putBoolean("cockpit_side", cockpit).apply();
        BoardActivity a = ui;
        if (a != null) a.evalJs("window.goSide && goSide('" + (cockpit ? "cockpit" : "talk") + "')");
    }

    private JSONObject deckJson() throws Exception {
        /* phone：手机能用它的哪一版。手机看到它，才知道可以问座舱的事、看摄像头。front：车机上正开着鸣野 */
        return deck.json().put("phone", 1).put("front", BoardActivity.isForeground()).put("read", sp.getInt("cockpit_read", 0) >= COCKPIT_TERMS).put("side", sp.getBoolean("cockpit_side", false)).put("ball", sp.getBoolean("ball", true)).put("ver", AppVersion.CODE);
    }

    /** op: turn 开、关 / side 在看哪一边，edge = 左边那一列多宽，bay = 给悬浮球留的一块 [左, 上, 宽, 高] / full 整屏、退出整屏 / apps 车机里的软件，open 打开一个 / old 去卸载以前的「座舱工坊」 / again 没启动起来，再叫一次 */
    private JSONObject deck(JSONObject b) throws Exception {
        boolean yes = b.optBoolean("on");
        BoardActivity a = inline.get() != null ? null : ui;
        switch (b.optString("op")) {
            case "turn":
                if (yes && !b.optBoolean("sure") && sp.getInt("cockpit_read", 0) < COCKPIT_TERMS) return errObj("要先看完说明");
                if (b.optBoolean("sure")) sp.edit().putInt("cockpit_read", COCKPIT_TERMS).putLong("cockpit_read_at", System.currentTimeMillis()).commit();
                // 座舱里没有喊话键，头一次打开时把悬浮球也带上。以后要不要由车主自己定
                if (yes && !deck.on()) sp.edit().putBoolean("ball", true).apply();
                deck.turn(yes);
                if (yes) Perms.show(app);
                applyBall();
                break;
            case "side":
                if (a == null) break;
                JSONArray o = b.optJSONArray("bay");
                a.side(yes, b.optInt("edge"), o == null ? null : new Rect(o.getInt(0), o.getInt(1), o.getInt(0) + o.getInt(2), o.getInt(1) + o.getInt(3)));
                if (sp.getBoolean("cockpit_side", false) != yes) sp.edit().putBoolean("cockpit_side", yes).apply();          // 下次打开还在这一边
                break;
            case "full": if (a != null) a.full(yes); break;
            case "old": return openAppInfo(CockpitLink.OLD);
            case "again": deck.again(); break;
            case "open":
            case "map": {
                String why = b.optString("op").equals("map") ? AppList.map(app, b.optString("to")) : AppList.open(app, b.optString("id"));
                if (why != null) return errObj(why);
                break;
            }
        }
        return ok().put("deck", deckJson());
    }
    /** 仪表盘的使用说明改过几次。改了，已经开着的人也要再看一遍 */
    private static final int COCKPIT_TERMS = 1;

    // ---------------------------------------------------------------- 系统

    /**
     * 打开系统的悬浮窗授权页。SYSTEM_ALERT_WINDOW 是特殊权限，装上不等于拿到。
     * 车机 ROM 常把这一页藏起来：悬浮窗管理页 → 应用详情页 → 如实报错。
     */
    private JSONObject grantOverlay() {
        try {
            Intent it = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + app.getPackageName()));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (it.resolveActivity(app.getPackageManager()) == null) return openAppInfo(app.getPackageName());
            app.startActivity(it);
            return ok();
        } catch (Exception t) {
            return errObj("车机没有悬浮窗授权页，需要用 adb 授权");
        }
    }

    /** 普通应用没有权限停用别的应用，只能带用户去系统的「应用信息」页自己点 */
    JSONObject openAppInfo(String pkg) {
        try {
            app.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return ok();
        } catch (Exception t) {
            return errObj("车机没有应用信息页");
        }
    }

    /** 按设置显示或收起悬浮球；场景音、仪表盘开着时服务也要一直在 */
    void applyBall() {
        try { app.startForegroundService(new Intent(app, FloatBallService.class)); }
        catch (Exception e) { Log.w(TAG, "悬浮球启停失败: " + e); }
    }

    /** 自动 = 跟着车机的白天 / 夜间模式走 */
    boolean dark() {
        String t = sp.getString("theme", "auto");
        if (!"auto".equals(t)) return !"light".equals(t);
        return (app.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO;
    }

    private void loadSettings() {
        /* 1.9.0 以前每次打开都把默认的 7（更早是 5）存成用户设的，分不出来，都当没动过，用新的默认值 */
        if (!sp.getBoolean("vol_6", false)) {
            int was = sp.getInt("level", 7);
            SharedPreferences.Editor e = sp.edit().putBoolean("vol_6", true);
            if (was == 7 || was == 5 && !sp.getBoolean("vol_v2_migrated", false)) e.remove("level");
            e.putBoolean("vol_v2_migrated", true).apply();
        }
        /* 1.10.0 把响度合并进音量：1~7 档就是原来的「响亮」。原来用「最响」、自己调过音量的，加一档才和以前一样响 */
        if (!sp.getBoolean("vol_7", false)) {
            SharedPreferences.Editor e = sp.edit().putBoolean("vol_7", true);
            if (sp.getInt("loud", 2) == 2 && sp.contains("level") && sp.getInt("level", 0) > 0) e.putInt("level", Math.min(10, sp.getInt("level", 0) + 1));
            e.apply();
        }
        WavUtil.volumeLevel = clamp(sp.getInt("level", WavUtil.VOLUME_DEFAULT), 0, 10);
        WavUtil.sfxVolumeLevel = clamp(sp.getInt("sfx_level", WavUtil.SFX_VOLUME_DEFAULT), 0, 10);
        WavUtil.voiceMode = clamp(sp.getInt("voice_mode", WavUtil.VOICE_NORMAL), 0, 4);
        mode = sp.getString("mode", QNX);
        CarFile f = Cars.now(app);
        ExtPlayer.hdWay = clamp(sp.getInt("hd", f.hd), 0, 2);
        Outside.wakeMs = clamp(sp.getInt("wake_ms", f.wake), 0, Outside.WAKE_MAX);
        Outside.hiss = sp.getBoolean("wake_hiss", f.hiss);
        Phrases.who = Voices.get(app).sure(sp.getString("say_who", "f"));
        limits();
    }

    // ---------------------------------------------------------------- 音频工具

    static String dbfs(int peak) {
        if (peak <= 0) return "-inf";
        return String.format(java.util.Locale.US, "%.1fdB", 20 * Math.log10(peak / 32768.0));
    }

    /**
     * 整段重采样：降采样前先做两级低通，不然高频会折叠进来变成一层「沙沙」声
     * （实车反馈的「不清晰、像吞了频段」就是它），再线性插值。
     */
    static byte[] resample(byte[] pcm, int from, int to) {
        if (from == to) return pcm;
        int inN = pcm.length / 2;
        int outN = (int) ((long) inN * to / from);
        if (outN < 1) return new byte[0];
        double[] src = new double[inN];
        for (int i = 0; i < inN; i++)
            src[i] = (short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8));
        if (from > to) {
            double fc = to * 0.45;                 // 留 10% 过渡带给插值自身
            double w = 2 * Math.PI * fc / from;
            double cs = Math.cos(w), al = Math.sin(w) / (2 * 0.707), a0 = 1 + al;
            double b0 = ((1 - cs) / 2) / a0, b1 = (1 - cs) / a0, b2 = ((1 - cs) / 2) / a0;
            double a1 = (-2 * cs) / a0, a2 = (1 - al) / a0;
            double z1 = 0, z2 = 0, z1b = 0, z2b = 0;
            for (int i = 0; i < inN; i++) {
                double y = b0 * src[i] + z1;
                z1 = b1 * src[i] - a1 * y + z2;
                z2 = b2 * src[i] - a2 * y;
                double y2 = b0 * y + z1b;
                z1b = b1 * y - a1 * y2 + z2b;
                z2b = b2 * y - a2 * y2;
                src[i] = y2;
            }
        }
        byte[] out = new byte[outN * 2];
        double ratio = (double) from / to;
        for (int i = 0; i < outN; i++) {
            double x = i * ratio;
            int i0 = (int) x;
            int i1 = Math.min(inN - 1, i0 + 1);
            double t = x - i0;
            short v = (short) Math.round(src[i0] * (1 - t) + src[i1] * t);
            out[i * 2] = (byte) (v & 0xFF);
            out[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
        }
        return out;
    }

    // ---------------------------------------------------------------- 回调页面

    private interface Task { JSONObject run() throws Exception; }

    private String async(final Task t, int jsId) {
        if (inline.get() != null) {
            try { return sync(t.run()); }
            catch (Exception e) { Log.w(TAG, "接口出错: " + e); return sync(errObj(msg(e))); }
        }
        final int id = jsId > 0 ? jsId : ++callSeq;
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject r;
                try { r = t.run(); }
                catch (Exception e) { Log.w(TAG, "接口出错: " + e); r = errObj(msg(e)); }
                catch (OutOfMemoryError e) { Log.slip("页面要的一件事", e); r = errObj("内存不够，没做成"); }
                BoardActivity a = ui;
                if (a != null) a.evalJs("window.__carTalkResolve(" + id + "," + JSONObject.quote(r.toString()) + ")");
            }
        }, "cartalk-api").start();
        return "{\"sync\":false,\"id\":" + id + "}";
    }

    private static String sync(JSONObject data) {
        try { return new JSONObject().put("sync", true).put("data", data).toString(); }
        catch (Exception e) { return "{\"sync\":true,\"data\":{\"ok\":false}}"; }
    }

    static JSONObject ok() {
        try { return new JSONObject().put("ok", true); } catch (Exception e) { return new JSONObject(); }
    }

    static JSONObject errObj(String m) {
        try { return new JSONObject().put("ok", false).put("error", m == null ? "" : m); }
        catch (Exception e) { return new JSONObject(); }
    }

    private static String msg(Exception e) { return plain(e, "操作失败，请重试"); }

    /** 能给人看的原因。系统自己抛的是英文，只留在日志里 */
    static String plain(Throwable e, String other) {
        String m = e.getMessage();
        return m != null && m.matches("(?s).*[\\u4e00-\\u9fa5].*") ? m : other;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
