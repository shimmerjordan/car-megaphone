package com.cockpitlab.car;

import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * 鸣野（主进程）和座舱（:cockpit）之间说的话。两边是同一个安装包里的代码，编号写在一处就够。
 * 这里是鸣野那一头用的；座舱那一头见 CockpitService。
 */
public final class Gate {
    static final String TAG = "com.cockpitlab.car.Gate";
    /** 鸣野 → 座舱。HELLO 认一下，互相报版本；CALL 办一件事；PULL 要新数据；FRONT 座舱的界面在不在前面；LINES 替它读的日志；EYE、BLIND 要、不要一块摄像头；LEAVE 收拾干净退出 */
    static final int HELLO = 1, CALL = 2, PULL = 3, FRONT = 4, LINES = 5, EYE = 6, BLIND = 7, LEAVE = 8;
    /** 座舱 → 鸣野。EYESAY 那一块摄像头为什么没有画面；WANT 要替它读哪些程序的日志，空的是不用 */
    static final int EYESAY = 21, WANT = 22;
    /** EYESAY 里的这一句不光是给人看的：那一格的画布画不上去了，要换一块新的来 */
    public static final String ANEW = "画面接不上了，正在重新来";
    /** 再长就走管道：一次 Binder 来回最多 1 MB，还是几个线程合用的 */
    private static final int INLINE = 96 << 10;

    interface Fill { void on(Parcel p); }
    interface Read<T> { T on(Parcel p) throws IOException; }

    /** 说一句，等回话。对面没了、没听懂返回 null */
    static <T> T ask(IBinder to, int code, Fill in, Read<T> out) {
        if (to == null) return null;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(TAG);
            if (in != null) in.on(d);
            if (!to.transact(code, d, r, 0)) return null;
            r.readException();
            return out == null ? null : out.on(r);
        } catch (RemoteException | IOException | RuntimeException e) {
            return null;
        } finally { d.recycle(); r.recycle(); }
    }

    /** 说一句就走 */
    static boolean tell(IBinder to, int code, Fill in) {
        if (to == null) return false;
        Parcel d = Parcel.obtain();
        try {
            d.writeInterfaceToken(TAG);
            if (in != null) in.on(d);
            return to.transact(code, d, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException | RuntimeException e) {
            return false;
        } finally { d.recycle(); }
    }

    // ------------------------------------------------------------ 鸣野那一头

    /** 认一下。back 是听它说话的，version 是鸣野跑着的版本。返回座舱跑着的版本，0 是没回答 */
    public static int hello(IBinder to, final IBinder back, final int version) {
        Integer v = ask(to, HELLO, p -> { p.writeStrongBinder(back); p.writeInt(version); }, Parcel::readInt);
        return v == null ? 0 : v;
    }

    /** 办一件事：一句 JSON 进，一句 JSON 出。会等，不能在主线程上。对面没了返回 null */
    public static String call(IBinder to, final String json) { return ask(to, CALL, p -> p.writeString(json), Gate::text); }

    /** 谁在取数据：座舱的网页，鸣野的声浪 */
    public static final int PAGE = 0, HOWL = 1;
    /** 从 after 以后变了的数据，没有新的是空的。对面没了返回 null。who 各记各的；need 不是 null 时，顺便说接着还要用哪几样 */
    public static String pull(IBinder to, final long after, final int who, final String need) {
        return ask(to, PULL, p -> { p.writeLong(after); p.writeInt(who); p.writeString(need); }, Gate::text);
    }

    /** 座舱的界面在不在前面 */
    public static void front(IBinder to, final boolean on) { tell(to, FRONT, p -> p.writeInt(on ? 1 : 0)); }

    /** 替它读到的日志，一行一条；ages 是每一行写下来以后过了多久（毫秒）。送不出去返回 false */
    public static boolean lines(IBinder to, final List<String> l, final long[] ages) {
        return tell(to, LINES, p -> { p.writeStringList(l); p.writeLongArray(ages); });
    }

    /** 把一块摄像头画到 s 上。seat 是哪个位置，view 是怎么拉直 */
    public static void eye(IBinder to, final String slot, final String seat, final String view, final Surface s, final int w, final int h) {
        tell(to, EYE, p -> { p.writeString(slot); p.writeString(seat); p.writeString(view); p.writeInt(w); p.writeInt(h); s.writeToParcel(p, 0); });
    }

    public static void blind(IBinder to, final String slot) { tell(to, BLIND, p -> p.writeString(slot)); }

    /** 收回画面、退出。它走了以后这个 Binder 就断了。again：马上还会有一份新的起来，记下正在投的那几块，让它接着投 */
    public static void leave(IBinder to, final String why, final boolean again) { tell(to, LEAVE, p -> { p.writeString(why); p.writeInt(again ? 1 : 0); }); }

    /** 座舱说的话，在 Binder 线程上 */
    public abstract static class Ear extends android.os.Binder {
        /** 那一块摄像头的状况，空的是有画面 */
        protected abstract void eye(String slot, String text);
        /** 要替它读哪些程序的日志 */
        protected abstract void want(List<String> programs);

        @Override protected final boolean onTransact(int code, Parcel d, Parcel r, int flags) throws RemoteException {
            if (code != EYESAY && code != WANT) return super.onTransact(code, d, r, flags);
            d.enforceInterface(TAG);
            if (getCallingUid() != android.os.Process.myUid()) throw new SecurityException("只认自己");
            if (code == EYESAY) { String s = d.readString(); eye(s, d.readString()); } else want(d.createStringArrayList());
            return true;
        }
    }

    // ------------------------------------------------------------ 长的文字

    static void text(Parcel r, String s) {
        byte[] b;
        try { b = (s == null ? "" : s).getBytes("UTF-8"); } catch (IOException e) { throw new IllegalStateException(e); }
        if (b.length <= INLINE) { r.writeInt(0); r.writeByteArray(b); return; }
        try {
            final ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
            final byte[] all = b;
            Thread t = new Thread(() -> {
                try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(p[1])) { o.write(all); } catch (IOException e) { /* 对面不要了 */ }
            }, "gate-text");
            t.setDaemon(true);
            t.start();
            r.writeInt(1);
            p[0].writeToParcel(r, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
        } catch (IOException e) { throw new IllegalStateException("送不过去：" + e.getMessage()); }
    }

    private static String text(Parcel r) throws IOException {
        if (r.readInt() == 0) { byte[] b = r.createByteArray(); return b == null ? "" : new String(b, "UTF-8"); }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.CREATOR.createFromParcel(r))) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
        return o.toString("UTF-8");
    }

    private Gate() { }
}
