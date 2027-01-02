package com.cockpitlab.car;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * 主进程和画面进程之间说的话。两边是同一个安装包，编号写在一处就够。
 *
 * 每块副屏的画面单独一个进程：网页内核卡住、崩了，或者哪块屏不取画面，都碍不着中控和另一块屏。
 */
final class Wire {
    static final String TAG = "com.cockpitlab.car.Wire";
    /** 画面 → 主进程。PULL 每一帧来一次，主进程靠它知道画面还在动；VEIL 是停住了、自己先擦掉了；CAM 是要、不要一块摄像头，见 CamSlots */
    static final int PULL = 1, READY = 2, STAT = 3, LOG = 4, VEIL = 5, GONE = 6, CAM = 7;
    /** 主进程 → 画面。CAMSAY 是那一块摄像头为什么没有画面 */
    static final int OPEN = 11, CLOSE = 12, CAMSAY = 14;

    interface Fill { void on(Parcel p); }
    interface Read<T> { T on(Parcel p); }

    /** 说一句，等回话。对面没了就返回 null */
    static <T> T call(IBinder to, int code, Fill in, Read<T> out) {
        if (to == null) return null;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(TAG);
            if (in != null) in.on(d);
            to.transact(code, d, r, 0);
            r.readException();
            return out == null ? null : out.on(r);
        } catch (RemoteException e) {
            return null;
        } finally { d.recycle(); r.recycle(); }
    }

    /** 说一句就走，不等 */
    static void tell(IBinder to, int code, Fill in) {
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeInterfaceToken(TAG);
            if (in != null) in.on(d);
            to.transact(code, d, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            // 对面已经没了，由看着它的那一边处理
        } finally { d.recycle(); }
    }

    private Wire() { }
}
