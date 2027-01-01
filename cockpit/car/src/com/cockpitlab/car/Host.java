package com.cockpitlab.car;

import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** 座舱嵌在鸣野里跑，这几样由鸣野给。进程一起来就交进来，见 {@link App#enter} */
public interface Host {
    /** 鸣野还要不要它跑着。被系统收走以后，系统会自己再拉起来，那时候先问一声 */
    boolean wanted();
    /** 正在跑的这一版安装包里的文件，path 从 assets/cockpit 里面算起。没有就抛 FileNotFoundException */
    InputStream open(String path) throws IOException;
    /** 通知栏的小图标 */
    int icon(Context c);
    /** 正在跑的是哪一版，不一定是装着的那一版 */
    String version();
    int code();
    /** 仓库里的一个文字文件，path 从仓库最外面算起。要上网，会等；取不到时，抛的话能直接给人看 */
    String repo(String path) throws IOException;
    /** 能不能把日志包直接发给作者 */
    boolean tells();
    /** 发给作者，返回编号。要上网，会等；发不出去时，抛的话能直接给人看 */
    String tell(File zip) throws IOException;
    /** 点通知要打开的界面 */
    Intent home(Context c);
    /** 界面卡死，这个进程马上要自己结束 */
    void stuck(String why);
}
