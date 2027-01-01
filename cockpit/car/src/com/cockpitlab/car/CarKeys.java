package com.cockpitlab.car;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.sig.KeyFeed;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;

/**
 * 车机自带的适配服务，只问不改：给一个键名，它回答现在是什么。普通应用就能问。
 *
 * 这个服务还能改车上的设置。那些请求一种也不写进来，测试会查这个文件。
 */
final class CarKeys implements Platform.Keys {
    private static final String NAME = "com.beantechs.adapterservice", FACE = NAME + ".remote.IPlatformAdapter";
    /** 问一个键，只读。别的编号会改车上的东西，不许加 */
    private static final int GET = 3;

    private final String me;
    private volatile IBinder at;

    /** me 是本应用的包名，问的时候要报上 */
    CarKeys(String me) { this.me = me; }

    @Override public void open() throws Exception {
        at = null;
        IBinder b;
        try { b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, NAME); }
        catch (InvocationTargetException e) { throw e.getCause() instanceof SecurityException ? (SecurityException) e.getCause() : e; }
        if (b == null) throw new IOException(KeyFeed.NONE);
        try {
            String face = b.getInterfaceDescriptor();
            if (!FACE.equals(face)) throw new IOException(KeyFeed.ODD + face);
        } catch (RemoteException e) { throw new IOException("服务断开了"); }
        at = b;
    }

    @Override public String get(String key) throws Exception {
        Parcel ask = Parcel.obtain(), say = Parcel.obtain();
        try {
            ask.writeInterfaceToken(FACE);
            ask.writeString(me);
            ask.writeString(key);
            if (!at.transact(GET, ask, say, 0)) throw new IOException("服务不认这种问法");
            say.readException();
            return say.readString();
        } catch (RemoteException e) { throw new IOException("服务断开了"); }
        finally { ask.recycle(); say.recycle(); }
    }
}
