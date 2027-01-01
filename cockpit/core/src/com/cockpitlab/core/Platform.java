package com.cockpitlab.core;

import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Tape;
import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.net.Tell;
import com.cockpitlab.core.up.Fetch;
import com.cockpitlab.core.up.Updater;

import java.io.Closeable;
import java.io.File;
import java.util.List;
import java.util.Map;

/** 核心对外部环境的全部要求。车机 APK 和电脑仿真器各实现一份，其余代码完全相同。 */
public interface Platform extends Guard.Clock {
    final class Screen {
        public final int id, w, h, dpi;
        public final String name;
        public final boolean main;
        /** 系统标明可以给普通应用投放内容 */
        public final boolean presentation;

        public Screen(int id, String name, int w, int h, int dpi, boolean main, boolean presentation) {
            this.id = id;
            this.name = name;
            this.w = w;
            this.h = h;
            this.dpi = dpi;
            this.main = main;
            this.presentation = presentation;
        }

        /** 用来认出“还是上次那块屏”。编号、名称、尺寸任何一个变了都要重新试投 */
        public String sign() { return id + "|" + name + "|" + w + "x" + h; }
    }

    interface Draw { void draw(Gfx g, int w, int h); }

    /** 能整个打开看的存储：车机自己的，插着的 U 盘 */
    final class Disk {
        public final String id, label;
        public final File dir;
        public final boolean writable;
        /** id 是 disk，或者 usb- 开头 */
        public Disk(String id, String label, File dir, boolean writable) { this.id = id; this.label = label; this.dir = dir; this.writable = writable; }
    }

    interface TextBack { void text(String s); }

    /** 应用私有目录：设置、日志、主题 */
    File dir();
    /** 手机传来的文件 */
    File inbox();
    /** 车机公共下载目录，没有权限时为 null */
    File shared();
    /** 整个车机存储和 U 盘。没有权限时是空的 */
    default List<Disk> disks() { return java.util.Collections.<Disk>emptyList(); }

    List<Screen> screens();

    /** 投之前还缺什么（例如悬浮窗权限）。不缺返回 null；缺的话返回给用户看的话，并尽量打开对应的设置页 */
    String missing(Screen s, boolean overlay);
    /** 在界面线程上创建窗口，失败必须抛异常 */
    void open(String out, Screen s, boolean overlay) throws Exception;
    void close(String out);
    /** 即使当前未投屏，也主动往该副屏刷入几帧全透明画面并销毁窗口，清除可能残留的残影以恢复原厂显示 */
    void clearDisplay(Screen s, boolean overlay);
    /** 画面送不到屏幕上时，返回给用户看的原因；正常返回 null */
    String trouble(String out);

    void runUi(Runnable r);

    /** 离屏画一张图并编码。jpeg 为 false 时用 PNG */
    byte[] render(int w, int h, boolean jpeg, Draw d) throws Exception;

    /** 屏上真正显示的画面，JPEG，最宽 width。没有自己的画面在上面，或者取不到，返回 null */
    default byte[] grab(String screen, int width) { return null; }

    /** 随应用带着的文件，比如 web/art/thumb/cat.webp。没有就返回 null */
    default byte[] asset(String path) { return null; }

    /** 替手机在中控页上点一下，位置是 0~1。中控页不在前面时返回 false，由核心自己的界面来接 */
    default boolean tap(float fx, float fy) { return false; }

    /** 在中控页和“采集和调试”之间换。应用不在前面时返回 false */
    default boolean tools(boolean on) { return false; }

    /** 页面上只有这个平台才有的动作，中控页和手机都能用。不认识的返回 null；facts 是问状况，盖在核心报的上面 */
    default Object page(String act, Map<String, Object> m) throws Exception { return null; }

    /** 诊断报告里的环境信息，不含车架号、位置、序列号 */
    Map<String, Object> facts();

    /** 摄像头和小窗。没有就返回 null */
    default Eyes eyes() { return null; }

    /** 能直接把日志发给作者。这个安装包没有收件地址时返回 null */
    default Tell tell() { return null; }

    /** 去仓库取文件用的。不能上网的返回 null */
    default Fetch net() { return null; }

    /** 车机型号和系统版本，用来挑车型配置 */
    default String model() { return ""; }
    default String build() { return ""; }

    /** 应用自己的更新。仿真器里没有，返回 null */
    default Updater updates() { return null; }

    /** 装一个安装包。是本应用的新版就自己换上，别的打开系统安装界面，最后一步由人在车机屏幕上确认。返回给用户看的话 */
    String install(File apk) throws Exception;

    void askText(String title, String initial, TextBack back);

    /** 在车机的安卓上跑一条只读的命令，它说的话一行一条；跑不了是空的。只用来看开机的情况和自己留下的出错记录 */
    default List<String> lines(String... cmd) { return java.util.Collections.<String>emptyList(); }

    /** 系统里没有截屏确认框，地图画面用不了 */
    default boolean mapNone() { return false; }

    /** 一启动就去连实车数据。仿真器和测试里由人来连 */
    default boolean eager() { return true; }

    /** 现在要不要定位、要不要姿态。每秒在界面线程上说一次，不要的就关掉，省得一直在算 */
    default void sense(boolean gps, boolean tilt) { }

    /** 连接或断开车辆接口。真车上是只读的标准 Car API，仿真器里是虚拟车 */
    void carLink(boolean on);

    /** 安卓标准的车辆服务有没有用。坦克 400 上它只有样板数据，那里就不提、不连，也不要那几项权限 */
    default boolean carService() { return true; }

    // ---- 方向盘加热：用安卓的无障碍替人按空调上的按钮，要车主自己在系统设置里打开

    /** 无障碍打开了，能用了 */
    default boolean steerHeatReady() { return false; }
    /** 在车机屏幕上打开系统的无障碍设置页 */
    default boolean steerHeatOpenSettings() { return false; }
    /** 按一下“方向盘加热”，空调没打开就先打开它。finger 为真时像手指那样点。按了返回 null，没按返回原因。不能在界面线程上调用 */
    default String steerHeatPress(boolean finger) { return "这里没有空调"; }
    /** 空调画面是替人打开的，就收起来。收不起来返回要告诉人的话 */
    default String steerHeatFinish() { return null; }
    /** 把看得见的空调按钮记进日志，返回给人看的话 */
    default String steerHeatDump() { return "这里没有空调"; }

    // ---- 采集，全部只读

    /** 车外 QNX 的地址，“主机:端口”。null 是听车型配置的，空的是这里没有，只有测试和模拟器才自己定 */
    default String qnx() { return null; }
    /** 车内总线的名字服务可能在哪，“主机:端口”。null 是听车型配置的，空的是这里没有总线 */
    default List<String> bus() { return java.util.Collections.<String>emptyList(); }

    /**
     * 车机自带的适配服务，只问不改：给一个键名，回答现在是什么。
     * 只用得到这两个动作。设置车辆、登记回调、别的服务，一律不许加进来。
     */
    interface Keys {
        /** 接上。没有这个服务、不让连，抛异常，消息给人看 */
        void open() throws Exception;
        /** 问一个键。没有这个键返回 null；断了抛异常 */
        String get(String key) throws Exception;
    }
    /** 没有适配服务返回 null */
    default Keys keys() { return null; }
    /** 本机 ADB 的端口 */
    int adbPort();
    /** 把平台这边能读的参数一项一项交给 shelf。在后台线程上调用，可以慢 */
    void collect(Capture.Shelf shelf) throws Exception;
    /** 采集期间盯着会变的东西，变了就往 tape 上记。关掉返回值就停 */
    Closeable watch(Tape tape) throws Exception;
    /** 补采清单里的一行。s 为 null 时只回答认不认识 */
    boolean extra(String line, Capture.Sheet s) throws Exception;

    /** 界面卡死时的最后手段：退出自己，让原车画面回来 */
    void panic(String why);
    /**
     * 界面多少秒没有响应才算卡死。副屏在自己的进程里画，车速也不经过界面线程，所以不用急着退：
     * 刚开机时车机很忙，太急了会白白锁屏
     */
    default int patience() { return 12; }

    String version();
}
