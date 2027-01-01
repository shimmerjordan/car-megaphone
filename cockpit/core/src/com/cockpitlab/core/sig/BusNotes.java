package com.cockpitlab.core.sig;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 头几次连总线的保险：走过几次没事、正在走哪条路、是不是锁住了。座舱和鸣野是两个进程，都可能去连，所以合用一个文件，
 * 一边走过没事的，另一边不用从头再来；一边锁住了，另一边也不连。
 *
 * 看的时候总看文件里最新的；改的时候先占住，读出来、改好、落盘再放开。谁在连也靠它：连着的那个占着 bus.lock，它没了系统会自己放开。
 */
public final class BusNotes {
    /** 隔这么久才再看一眼文件：一次判断要问好几项 */
    private static final long LOOK = 200_000_000L;

    private final File file, door;
    private final String who;
    private Map<String, Object> data = new LinkedHashMap<String, Object>();
    private long seen;
    /** 读过；写不进去，以后只记在内存里 */
    private boolean read, stuck;
    private RandomAccessFile hold;

    /** dir 是座舱的目录，两个进程都读写得到。who 是哪个进程，座舱的是空的 */
    public BusNotes(File dir, String who) {
        this.who = who;
        dir.mkdirs();
        file = new File(dir, "bus.json");
        door = new File(dir, "bus.lock");
    }

    public synchronized Object raw(String k) { look(); return data.get(k); }
    public synchronized double num(String k, double def) { look(); return Json.num(data, k, def); }
    public synchronized String str(String k, String def) { look(); return Json.str(data, k, def); }
    /** 车主让不让读。两个进程都能拨，所以和保险记在一起；记在座舱的设置里，后写的会把先写的盖掉 */
    public boolean on() { return !Boolean.TRUE.equals(raw("busOff")); }
    public void on(boolean yes) { set("busOff", yes ? null : (Object) true); }
    /** 写进报告 */
    public synchronized Map<String, Object> all() { look(); return new LinkedHashMap<String, Object>(data); }

    /** 正连着的那一笔、退出过几次，各记各的：另一边好好地连着，不能当成自己没退干净 */
    String mine(String k) { return k + who; }

    private void look() { if (!read || !stuck && System.nanoTime() - seen > LOOK) load(); }

    private void load() {
        read = true;
        seen = System.nanoTime();
        // 读不出来就当没走过：头一次要停稳，这是安全的一侧。正被换掉的那一下打不开，就还用上次看到的
        try { data = file.exists() ? Json.parseObj(Prefs.read(file)) : new LinkedHashMap<String, Object>(); }
        catch (IOException e) { /* 下次再看 */ }
        catch (Json.ParseError e) { data = new LinkedHashMap<String, Object>(); }
    }

    /** 一次改几项，null 是删掉。返回 false 是没写进去 */
    public synchronized boolean set(Object... kv) {
        synchronized (BusNotes.class) {
            RandomAccessFile f = null;
            try {
                f = new RandomAccessFile(new File(file.getPath() + ".lock"), "rw");
                f.getChannel().lock();
                if (!stuck) load();
                change(kv);
                Prefs.writeAtomic(file, Json.pretty(data).getBytes("UTF-8"));
                stuck = false;
                return true;
            } catch (IOException e) {
                // 这一次开着的时候，照新的算：锁住就是锁住
                change(kv);
                stuck = true;
                return false;
            } finally { shut(f); }
        }
    }

    private void change(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>(data);
        for (int i = 0; i + 1 < kv.length; i += 2) if (kv[i + 1] == null) m.remove(String.valueOf(kv[i])); else m.put(String.valueOf(kv[i]), kv[i + 1]);
        data = m;
    }

    // ------------------------------------------------------------ 同一时刻只有一个在连

    /** 这个进程里占着的。系统的锁是按进程算的：再打开一次、关上，原来那把就没了，所以自己人占着就不去碰那个文件 */
    private static final Set<String> HELD = new HashSet<String>();

    /** 占住，占不到返回 false：另一个进程正连着，或者自己上一条还没断干净 */
    boolean take() {
        synchronized (HELD) {
            if (HELD.contains(door.getPath())) return false;
            RandomAccessFile f = null;
            try {
                f = new RandomAccessFile(door, "rw");
                if (f.getChannel().tryLock() != null) {
                    hold = f;
                    HELD.add(door.getPath());
                    return true;
                }
            } catch (IOException e) { /* 占不了就当有人在用，宁可不连 */ }
            shut(f);
            return false;
        }
    }

    /** 断开了，让给别人 */
    void free() {
        synchronized (HELD) {
            if (hold == null) return;
            shut(hold);
            hold = null;
            HELD.remove(door.getPath());
        }
    }

    private static void shut(RandomAccessFile f) { if (f != null) try { f.close(); } catch (IOException e) { /* 锁跟着文件一起没了 */ } }
}
