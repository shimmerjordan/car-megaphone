package com.cockpitlab.core.sig;

import java.util.List;
import java.util.Map;

/**
 * 读总线的那几个类（{@link BusFeed}、BusRun、BusLink）向外面要的东西，它们不认识整个座舱。
 * 座舱里的是 {@link CabinBus}；座舱没在跑、鸣野的声浪自己读几样的时候，是鸣野主进程里的另一份。
 * 几个线程都会来问，都要马上回答。
 */
public interface BusHost {
    /** 开机以来的毫秒数，两个进程一样 */
    long up();
    /** 哪一次开机；车机系统是哪一版 */
    String boot();
    String build();
    /** 名字服务可能在哪，“主机:端口” */
    List<String> at();
    /** 读到的数交给它。换了配置就是新的，开始的时候拿一次 */
    Hub hub();
    /** 头几次连接的保险记在这里，两个进程合用 */
    BusNotes notes();

    /** {@link Needs} 里的这几样有没有人要 */
    boolean needed(int what);
    /** 一直在变的数，最快多少毫秒交一次 */
    long often();
    /** 安全模式，不读 */
    boolean safe();
    /** 正在采集：日志让给它了，不算断 */
    boolean busy();

    /** 车上的日志最近一次说话是什么时候，0 是一行都没有过 */
    long link();
    /** 停好了：P 挡，没在动 */
    boolean parked();
    /** 有谁说车在走。own 是总线自己说的也算 */
    boolean moving(boolean own);
    /** 挡位，不知道是 null */
    String gear();
    /** 电源挡，4 是通电，不知道是 NaN */
    double ignition();
    /** 日志里最后说的发动机状态、哪一刻写的。没说过是 null */
    double[] engine();

    /** 总线还在说话，一秒一次 */
    void beat(long now);
    /** 没有数的那几项，各是为什么 */
    void why(Map<String, Object> m);
    /** 现在什么情况。action 是按钮上的字，没有是 null */
    void state(String text, String action, Runnable go);
    void info(String s);
    void warn(String s);
    void step(String s);
    void crash(Throwable e);
}
