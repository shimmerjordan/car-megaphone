package com.cockpitlab.droid;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import com.cockpitlab.core.net.Tell;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** 上报日志的收件地址，从安装包里取，用自己的签名打开。正式签名打的包才有，没有时是 null */
public final class Mail {
    private static boolean looked;
    private static Tell tell;

    public static synchronized Tell of(Context c) {
        if (looked) return tell;
        looked = true;
        try {
            InputStream in = Pack.open(c, "tell");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try {
                byte[] b = new byte[1024];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            } finally { in.close(); }
            tell = Tell.open(o.toByteArray(), certs(c));
        } catch (Exception e) { /* 这个包里没有，或者签名读不到，都当没有 */ }
        return tell;
    }

    /** 换过签名的有好几张，哪张打得开算哪张 */
    @SuppressWarnings("deprecation")
    private static List<byte[]> certs(Context c) throws PackageManager.NameNotFoundException {
        PackageManager p = c.getPackageManager();
        Signature[] s;
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo i = p.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            s = i.signingInfo.hasMultipleSigners() ? i.signingInfo.getApkContentsSigners() : i.signingInfo.getSigningCertificateHistory();
        } else s = p.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
        List<byte[]> l = new ArrayList<byte[]>();
        for (Signature x : s) l.add(x.toByteArray());
        return l;
    }

    private Mail() { }
}
