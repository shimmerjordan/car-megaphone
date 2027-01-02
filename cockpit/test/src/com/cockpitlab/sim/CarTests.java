package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.CarShelf;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.SongLine;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Sig;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.cockpitlab.sim.T.*;

/** 车型配置：规则读得对不对，坏文件拦不拦得住，换、收、核对、分享。 */
final class CarTests {
    private static final String HEAD = "Dec 29 18:31:07.260                    PRO.1654907                  PRO      0  ";

    /** 只有一条规则的配置 */
    private static Rule one(String list, Object... kv) throws IOException {
        CarFile f = CarFile.read(Json.write(Json.map("format", 1, "id", "test-car", "name", "试车", list, List.of(Json.map(kv)))));
        return f.all().get(0);
    }

    private static Rule line(String what, String line, Object... more) throws IOException {
        List<Object> l = new ArrayList<>(List.of("what", what, "prog", "PRO", "line", line));
        l.addAll(List.of(more));
        return one("lines", l.toArray());
    }

    /** 一行日志按这条规则算出来是多少。对不上是 null，没有这个数是“没有” */
    private static Object read(Rule r, String s) {
        double[] x = new double[4];
        if (!r.line.read(s, 0, x) || !r.fits(x)) return null;
        if (r.what.words != null) return r.word(x);
        double v = r.num(x);
        return v == Rule.NONE ? "没有" : Double.isNaN(v) ? null : (Object) v;
    }

    private static String bad(String list, Object... kv) { return fails(IOException.class, () -> one(list, kv)).getMessage(); }

    private static Map<String, Object> text(String id) throws IOException { return Json.parseObj(Files.readString(Path.of("cars", id + ".json"))); }

    private static Map<String, Object> page(PageApi p, Object... kv) { return Json.parseObj(p.call(Json.write(Json.map(kv)))); }

    private static Map<String, Object> cars(PageApi p, String what, Object... kv) {
        Map<String, Object> m = Json.map(kv);
        m.put("act", "spec");
        m.put("do", what);
        return Json.parseObj(p.call(Json.write(m)));
    }

    private static List<String> ids(Map<String, Object> m) {
        List<String> l = new ArrayList<>();
        for (Object o : Json.arr(m.get("list"))) l.add(Json.str(Json.obj(o), "id", ""));
        return l;
    }

    static void add() {
        SUITES.put("车型配置", g -> {
            g.test("一行日志的样子：要的数、旁边的数、随便什么、到此为止", () -> {
                Rule r = line("speed", "broadcast 65537,# {v}");
                eq(12.5, read(r, HEAD + "broadcast 65537,0 12.500000 0 1 ;  "));
                eq(null, read(r, HEAD + "broadcast 655370,0 12.5 ;  "));
                eq(null, read(r, HEAD + "broadcast 165537,0 12.5 ;  "));
                eq(null, read(r, HEAD + "broadcast 65537,0 ;  "));
                eq(null, read(r, HEAD + "broadcast 65537"));
                // 负数、没有小数、前面多几个空格
                r = line("amp", "broadcast 3997716,# {v}");
                eq(-4.8, read(r, HEAD + "broadcast 3997716,0 -4.8 ;"));
                eq(12.0, read(r, HEAD + "broadcast 3997716,0    12 ;"));
                eq(null, read(r, HEAD + "broadcast 3997716,0 - ;"));
                eq(null, read(r, HEAD + "broadcast 3997716,0 --3 ;"));
                // 一行里好几个数，取第三个；数不够就不算
                r = line("tp0", "[BroadcastTPMS]*FL: #, #, {v}");
                eq(222.0, read(r, "[BroadcastTPMS][667]ClusterBaseServer: FL: 1, 0, 222, 1, 0, 57, 0"));
                eq(null, read(r, "[BroadcastTPMS][667]ClusterBaseServer: FL: 1, 0"));
                eq(null, read(r, "[BroadcastTPMS][667]ClusterBaseServer: FR: 1, 0, 222, 1, 0, 57, 0"));
                // 旁边的数当条件、加进来
                r = line("tripMin", "TC data: #, {a}, {v}", "with", Json.map("a", 60), "if", Json.map("a", "0-999"), "bad", "60+");
                eq(127.0, read(r, "TC data: 426, 2, 7"));
                eq(null, read(r, "TC data: 426, 65535, 7"));
                eq("没有", read(r, "TC data: 426, 2, 65535"));
                // 到此为止
                r = line("shown", "speed = {v}$", "scale", 0.1);
                eq(7.3, read(r, "speed = 73  "));
                eq(null, read(r, "speed = 73 km"));
                // 中文字、方括号、点号都是原样的字，不是正则
                r = line("avmOn", "[VTVDO_DisplayOnOff][#]{v}");
                eq(1.0, read(r, "slog 0  [VTVDO_DisplayOnOff][631]1"));
                eq(null, read(r, "slog 0  xVTVDO_DisplayOnOffx[631]1"));
                // 整行都是同一个字也不会卡住
                long t = System.nanoTime();
                read(line("tp0", "aaaa*aaaa*aaaa*aaaa*aaaa {v}"), "a".repeat(20000));
                yes(System.nanoTime() - t < 1_000_000_000L, "太慢");
            });
            g.test("换算：倍数、加减、对照表、是和不是、无效的收回、离谱的不要", () -> {
                Rule r = line("fuel", "Fuel data : {v}", "scale", 0.1, "bad", "65535");
                eq(73.3, read(r, "single tank Fuel data : 733, 0"));
                eq("没有", read(r, "single tank Fuel data : 65535, 0"));
                // 油量最多是 100，超过的是读错了
                eq(null, read(r, "single tank Fuel data : 1733, 0"));
                r = line("output", "PowerPointer {v}", "add", -100, "min", -50);
                eq(-30.0, read(r, "PowerPointer 70"));
                eq(null, read(r, "PowerPointer 20"));
                r = line("lever", "gear = {v}", "map", Json.map("0", "P", "5,15-17", "D", "20+", "M"));
                eq("P", read(r, "gear = 0"));
                eq("D", read(r, "gear = 16"));
                eq("M", read(r, "gear = 900"));
                eq(null, read(r, "gear = 18"));
                r = line("brake", "brake = {v}", "on", "1+", "off", "0");
                eq(1.0, read(r, "brake = 2"));
                eq(0.0, read(r, "brake = 0"));
                eq(null, read(r, "brake = -1"));
                // 是和不是的，没写就是 1 和 0
                r = line("avmOn", "on = {v}");
                eq(1.0, read(r, "on = 1"));
                eq(null, read(r, "on = 2"));
                r = line("avmView", "renderId:*REAR", "is", "rear");
                eq("rear", read(r, "renderId:DISPLAY_2DREAR"));
                eq(null, read(r, "renderId:DISPLAY_2DFRONT"));
                // 乘出来的一串 9 去掉
                eq(10.4625, read(line("w0", "wheel {v}", "scale", 0.05625), "wheel 186"));
            });
            g.test("总线上的位置：编号和车上自己的清单一样，几位几位地取，旁边的标志说了算", () -> {
                // 车上自己的信号清单里就是这几个编号
                int[][] q = {{0x137, 119, 5, 20397008}, {0x251, 6, 4, 38863680}, {0x236, 111, 3, 37100528}, {0x221, 55, 4, 35724224}};
                for (int[] x : q) eq(x[3], one("bus", "what", "gearNo", "at", "0x" + Integer.toHexString(x[0]), "bit", x[1], "len", x[2]).sid());
                Rule r = one("bus", "what", "rpm", "at", "0x111", "bit", 47, "len", 16, "scale", 0.125, "if", Json.map("bit", 63, "len", 2, "is", "1"));
                byte[] d = {9, 0, 0, 0, 0, 0, 0x1d, (byte) 0xf0, 0x40};
                eq(7664L, r.raw(d, 1, 8));
                eq(958.0, r.num(7664));
                yes(r.good(r.flag.raw(d, 1, 8)) && !r.good(0) && !r.good(2), "标志认错了");
                // 跨着字节、不够长
                eq(0x1dfL, one("bus", "what", "rpm", "at", "0x111", "bit", 44, "len", 9).raw(new byte[]{0, 0, 0, 0, 0, 0x1d, (byte) 0xf0, 0}, 0, 8));
                eq(-1L, r.raw(d, 1, 6));
                // 全是 1 表示没有
                yes(r.num(65535) == Rule.NONE && Double.isNaN(r.num(-1)) && Double.isNaN(r.num(65534)), "无效的当真了");
                eq("总线 0x111", r.from());
            });
            g.test("适配服务的回答：一个数、一串里的第几个、没有的", () -> {
                Rule r = one("keys", "what", "wRL", "key", "car.basic.window_status", "index", 2, "on", "2-26", "off", "1");
                eq(1.0, r.num("{1,1,9,1}"));
                eq(0.0, r.num("{9,9,1,9}"));
                for (String s : new String[]{null, "", "<null>", "{1,1}", "{1,1,-1,1}", "1", "{1,1,x,1}", "{1,1,99,1}"}) yes(r.num(s) == Rule.NONE, "当真了：" + s);
                r = one("keys", "what", "baro", "key", "car.basic.baropressure", "scale", 0.1, "every", 10);
                eq(101.5, r.num("1015"));
                eq(10000, r.every);
                eq("P", one("keys", "what", "lever", "key", "car.basic.gear_status", "map", Json.map("3", "P")).word(" 3 "));
                // 和车主本人有关的不读
                for (String k : new String[]{"car.basic.vin", "car.user.info", "sys.account_id", "car.location.now", "sys.phone.number"}) yes(bad("keys", "what", "odo", "key", k).contains("车主本人"), k);
                yes(bad("keys", "what", "odo", "key", "car.basic.x;rm").contains("键名"), "写法不对的收下了");
            });
            g.test("写错的规则说得出错在哪", () -> {
                Object[][] q = {
                        {"不认识的信号", "what", "warp", "prog", "PRO", "line", "broadcast 1,0 {v}"},
                        {"缺少程序名", "what", "speed", "line", "broadcast 1,0 {v}"},
                        {"程序名的写法", "what", "speed", "prog", "PRO; rm", "line", "broadcast 1,0 {v}"},
                        {"要用 {v}", "what", "speed", "prog", "PRO", "line", "broadcast 1,0"},
                        {"大括号里", "what", "speed", "prog", "PRO", "line", "broadcast {v} {v}"},
                        {"大括号里", "what", "speed", "prog", "PRO", "line", "broadcast {x}"},
                        {"挨着", "what", "speed", "prog", "PRO", "line", "broadcast #{v}"},
                        {"文字太少", "what", "speed", "prog", "PRO", "line", "a: {v} #"},
                        {"map", "what", "lever", "prog", "PRO", "line", "gear = {v}"},
                        {"只能写", "what", "lever", "prog", "PRO", "line", "gear = {v}", "map", Json.map("1", "X")},
                        {"之间", "what", "ignition", "prog", "PRO", "line", "gear = {v}", "map", Json.map("1", 99)},
                        {"on 和 off", "what", "brake", "prog", "PRO", "line", "gear = {v}", "on", "1"},
                        {"只能写一种", "what", "brake", "prog", "PRO", "line", "gear = {v}", "on", "1", "off", "0", "map", Json.map("1", 1)},
                        {"scale", "what", "speed", "prog", "PRO", "line", "gear = {v}", "scale", 0},
                        {"scale", "what", "speed", "prog", "PRO", "line", "gear = {v}", "scale", "1"},
                        {"要写成", "what", "speed", "prog", "PRO", "line", "gear = {v}", "bad", "a-b"},
                        {"没有", "what", "speed", "prog", "PRO", "line", "gear = {v}", "if", Json.map("b", "1")},
                        {"try", "what", "speed", "prog", "PRO", "line", "gear = {v}", "try", "yes"}};
                for (Object[] x : q) {
                    String why = bad("lines", java.util.Arrays.copyOfRange(x, 1, x.length));
                    yes(why.contains((String) x[0]) && why.startsWith("第 1 条日志规则："), x[0] + " ≠ " + why);
                }
                yes(bad("bus", "what", "rpm", "at", "0x999", "bit", 1, "len", 1).contains("报文编号"), "编号");
                yes(bad("bus", "what", "rpm", "at", "0x111", "bit", 600, "len", 1).contains("bit"), "位置");
                yes(bad("bus", "what", "rpm", "at", "0x111", "len", 1).contains("缺少 bit"), "少了位置");
                yes(bad("bus", "what", "rpm", "at", "0x111", "bit", 1, "len", 40).contains("len"), "位数");
            });
            g.test("坏文件进不来：不是配置、太大、地址不在车里、格式更新", () -> {
                Map<String, Object> ok = Json.map("format", 1, "id", "test-car", "name", "试车");
                CarFile.read(Json.write(ok));
                Object[][] q = {{"不是车型配置", "format", 0}, {"先更新", "format", 2}, {"id", "id", "../x"}, {"id", "id", "A B"}, {"名字", "name", " "},
                        {"不是车里的地址", "link", Json.map("log", "8.8.8.8:23")}, {"不是车里的地址", "link", Json.map("log", "evil.com:23")}, {"193.18.1.200:23", "link", Json.map("log", "193.18.1.200")}, {"193.18.1.200:23", "link", Json.map("log", "193.18.1.200:99999")},
                        {"不是车里的地址", "link", Json.map("bus", List.of("1.2.3.4:5"))}, {"程序名", "link", Json.map("follow", List.of("PRO,x -c"))}, {"程序名", "link", Json.map("first", List.of("$(id)"))},
                        {"steer", "car", Json.map("steer", 900)}, {"shown", "car", Json.map("shown", List.of(1))}, {"报文编号", "record", List.of("0xffff")}};
                for (Object[] x : q) {
                    Map<String, Object> m = new java.util.LinkedHashMap<>(ok);
                    m.put((String) x[1], x[2]);
                    String why = fails(IOException.class, () -> CarFile.read(Json.write(m))).getMessage();
                    yes(why.contains((String) x[0]), x[0] + " ≠ " + why);
                }
                for (String s : new String[]{null, "", "[]", "{", "{\"a\":1}", "x".repeat(70000)}) fails(IOException.class, () -> CarFile.read(s));
                // 不认得的项丢掉，不跟着传下去
                Map<String, Object> m = new java.util.LinkedHashMap<>(ok);
                m.put("run", "rm -rf /");
                m.put("password", "x");
                String back = Json.write(CarFile.read(Json.write(m)).json());
                yes(!back.contains("rm -rf") && !back.contains("run") && !back.contains("password"), back);
                // 名字里的尖括号留着，页面自己当普通的字放；太长的截短
                m.put("name", "<b>" + "长".repeat(99));
                eq(40, CarFile.read(Json.write(m)).name.length());
            });
            g.test("自带的几份：都读得懂，写回去再读一样，目录里的版本对得上", () -> {
                for (String id : new String[]{CarShelf.FIRST, CarShelf.OTHER}) {
                    String s = Files.readString(Path.of("cars", id + ".json"));
                    CarFile a = CarFile.read(s), b = CarFile.read(Json.write(a.json()));
                    eq(Json.write(a.json()), Json.write(b.json()));
                    yes(s.length() < 40000, id + " 太大 " + s.length());
                    for (int i = 0; i < a.all().size(); i++) { eq(i, a.all().get(i).no); eq(a.all().get(i).mark(), b.all().get(i).mark()); }
                }
                CarFile f = Logs.car(CarShelf.FIRST);
                yes(f.name.contains("2024") && f.fits("noch sa8155_v35_p02") && f.checked("1553"), f.name);
                // 一样的规则不写两遍
                Set<String> seen = new HashSet<>();
                for (Rule r : f.all()) yes(seen.add(r.mark()), "重复了：" + r.from() + " " + r.what);
                // 画面上用的每一样都有来源
                Set<What> sure = new HashSet<>();
                for (Rule r : f.all()) if (!r.guess) sure.add(r.what);
                for (Sig s : List.of(Sig.SPEED, Sig.RPM, Sig.SOC, Sig.FUEL, Sig.RANGE, Sig.ODO, Sig.OUTPUT, Sig.IGNITION, Sig.COOLANT, Sig.OUT_TEMP)) yes(sure.contains(What.of(s.key)), "没有 " + s.label);
                // 后备的前面一定有主要的，不然永远排在后面
                for (Rule r : f.lines) yes(f.follow.contains(r.prog) || f.first.contains(r.prog) || r.spare, r.prog + " 平时不跟着读");
                Map<String, Object> index = Json.obj(Json.arr(Json.parse(Files.readString(Path.of("cars/index.json")))).get(0));
                eq(f.id, index.get("id"));
                eq(f.name, index.get("name"));
                eq(f.rev, index.get("rev"));
                eq(f.models, index.get("models"));
            });
            g.test("正在放的歌：每一格到后面固定的字为止；写错的说得出错在哪，照搬的不带", () -> {
                CarFile f = Logs.car(CarShelf.FIRST);
                SongLine.Said x = f.song.read(SongTests.Desk.media(1, "小城灯火（Live）(现场)", "陈小雨/阿树", 1, 223384, 61000), 0);
                eq("小城灯火（Live）(现场) 陈小雨/阿树 223384 61000 true true", x.title + " " + x.artist + " " + x.all + " " + x.now + " " + x.song + " " + x.play);
                x = f.song.read(SongTests.Desk.media(99, "", "", -100, -100, 0), 0);
                eq(" 0 false false", x.title + " " + x.all + " " + x.song + " " + x.play);
                // 断在半截的一行不算
                String half = SongTests.Desk.media(1, "小城灯火", "陈小雨", 1, 223384, 61000);
                eq(null, f.song.read(half.substring(0, half.indexOf("current")), 0));
                yes(f.follow.contains(f.song.prog), "平时不跟着读 " + f.song.prog);
                eq(Json.write(f.json().get("song")), Json.write(CarFile.read(Json.write(f.json())).json().get("song")));
                eq(null, f.only(List.of(), List.of()).song);
                for (String[] q : new String[][]{{"{title}) sub(", "打头"}, {"main({title}", "收尾"}, {"main({title}{artist})", "挨着"}, {"main({name})", "title"}, {"main({title}) sub({title})", "一次"}, {"main(*) sub(x)", "{title}"}}) {
                    String s = Json.write(Json.map("format", 1, "id", "my-car", "name", "我的车", "song", Json.map("prog", "HMI", "line", q[0])));
                    String m = fails(IOException.class, () -> CarFile.read(s)).getMessage();
                    yes(m.contains(q[1]), q[0] + "：" + m);
                }
                // 照搬坦克 400 的车，这一行没核对过
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                cars(new PageApi(s.start()), "use", "id", CarShelf.OTHER);
                eq(null, s.app().car().song);
                s.quit();
            });
            g.test("挑哪一份：车机型号对得上的，没有就用坦克 400 的；读不出来也打得开", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                eq(CarShelf.FIRST, s.start().car().id);
                eq(false, s.app().cars.list().get("picked"));
                s.quit();
                s.machine.model = "不认识的车机";
                eq(CarShelf.FIRST, s.start().car().id);
                // 默认给了坦克 400 的，页面要问一次；说先用着就不再问
                Map<String, Object> q = s.app().cars.brief();
                eq(List.of(false, false, false, false), List.of(q.get("fits"), q.get("any"), q.get("picked"), q.get("asked")));
                // 没答就关掉：不再问，但不算选了坦克 400 的。声浪看的是 picked
                cars(new PageApi(s.app()), "later");
                s.quit();
                q = s.start().cars.brief();
                eq(List.of(false, true), List.of(q.get("picked"), q.get("asked")));
                cars(new PageApi(s.app()), "keep");
                s.quit();
                q = s.start().cars.brief();
                eq(List.of(CarShelf.FIRST, true), List.of(q.get("id"), q.get("picked")));
                s.app().cars.use(CarShelf.OTHER);
                eq(true, s.app().cars.brief().get("any"));
                s.quit();
                eq(CarShelf.OTHER, s.start().car().id);
                // 选过的那份坏了
                PageApi p = new PageApi(s.app());
                String id = Json.str(cars(p, "add", "text", Json.write(Json.map("format", 1, "id", "my-car", "name", "我的车"))), "id", "");
                eq("my-car", id);
                eq("my-car", cars(p, "use", "id", id).get("now"));
                s.quit();
                Files.writeString(new File(s.machine.dir, "app/cars/my-car.json").toPath(), "{坏了");
                eq(CarShelf.FIRST, s.start().car().id);
                yes(said(s, "读不出来"), "没有记下来");
                s.quit();
            });
            g.test("其他车型：规则照搬坦克 400 的，但都要先核对，核对过的才给画面", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit c = s.start();
                PageApi p = new PageApi(c);
                eq(CarShelf.OTHER, cars(p, "use", "id", CarShelf.OTHER).get("now"));
                CarFile f = c.car();
                eq(Logs.car(CarShelf.FIRST).all().size(), f.all().size());
                for (Rule r : f.all()) yes(r.guess, "没核对就当真 " + r.from());
                eq(List.of(), f.knows(false));
                Rule speed = f.lines.stream().filter(r -> r.what == What.speed && r.prog.equals("PRO")).findFirst().orElseThrow();
                eq(null, cars(p, "say", "id", speed.mark(), "on", true).get("error"));
                eq(1L, c.car().all().stream().filter(r -> !r.guess).count());
                eq(List.of("实际车速"), c.car().knows(false));
                // 重开以后还记得；别的那份不受影响
                s.quit();
                c = s.start();
                eq(List.of("实际车速"), c.car().knows(false));
                eq(null, cars(new PageApi(c), "say", "id", speed.mark(), "on", false).get("error"));
                eq(List.of(), c.car().knows(false));
                yes(cars(new PageApi(c), "say", "id", "speed-00000000").get("error") != null, "没有的规则也认了");
                s.quit();
            });
            g.test("收下别人的：先看再收，和自带的重了就改名，删得掉，正用着的不能删", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                PageApi p = new PageApi(s.start());
                Map<String, Object> o = text(CarShelf.FIRST);
                o.put("name", "改过的");
                Map<String, Object> look = cars(p, "look", "text", Json.write(o));
                eq("改过的", look.get("name"));
                yes(Json.arr(look.get("knows")).contains("实际车速"), "看不出有什么");
                String id = Json.str(cars(p, "add", "text", Json.write(o)), "id", "");
                yes(id.matches("tank400-hi4t-2024-[0-9a-f]{4}"), id);
                eq(List.of(CarShelf.FIRST, CarShelf.OTHER, id), ids(cars(p, "list")));
                eq(id, cars(p, "use", "id", id).get("now"));
                yes(cars(p, "drop", "id", id).get("error").toString().contains("正在用"), "正用着也删了");
                yes(cars(p, "drop", "id", CarShelf.OTHER).get("error").toString().contains("自带"), "自带的也删了");
                cars(p, "use", "id", CarShelf.FIRST);
                eq(List.of(CarShelf.FIRST, CarShelf.OTHER), ids(cars(p, "drop", "id", id)));
                yes(cars(p, "add", "text", "{}").get("error").toString().contains("不是车型配置"), "坏的收下了");
                yes(cars(p, "use", "id", "../../settings").get("error") != null, "路径跑出去了");
                // 最多三十份
                for (int i = 0; i < 30; i++) eq("car-" + i, cars(p, "add", "text", Json.write(Json.map("format", 1, "id", "car-" + i, "name", "第 " + i))).get("id"));
                yes(cars(p, "add", "text", Json.write(Json.map("format", 1, "id", "car-30", "name", "多的"))).get("error").toString().contains("最多"), "没拦住");
                // 同一份再收一次是换掉
                eq("car-3", cars(p, "add", "text", Json.write(Json.map("format", 1, "id", "car-3", "name", "换过"))).get("id"));
                s.quit();
            });
            g.test("分享：写成文件，别人找得到、收得下，核对过的也在里面", () -> {
                Sim a = new Sim(tmp(), UiTests.SCREENS), b = new Sim(tmp(), UiTests.SCREENS);
                PageApi p = new PageApi(a.start()), q = new PageApi(b.start());
                a.machine.model = "另一种车机";
                cars(p, "use", "id", CarShelf.OTHER);
                Rule r = a.app().car().lines.get(0);
                cars(p, "say", "id", r.mark());
                new File(a.machine.dir, "Download").mkdirs();
                String file = Json.str(cars(p, "share", "name", "我的车 2025 款"), "file", "");
                yes(file.matches("车型-other-[0-9a-f]{4}\\.json"), file);
                new File(b.machine.dir, "Download").mkdirs();
                Files.copy(new File(a.machine.dir, "Download/" + file).toPath(), new File(b.machine.dir, "Download/x.json").toPath());
                Files.writeString(new File(b.machine.dir, "Download/别的.json").toPath(), "{\"a\":1}");
                List<Object> found = Json.arr(cars(q, "find").get("list"));
                eq(1, found.size());
                Map<String, Object> f = Json.obj(found.get(0));
                eq("我的车 2025 款", f.get("name"));
                eq("x.json", f.get("file"));
                String id = Json.str(cars(q, "take", "at", f.get("at")), "id", "");
                cars(q, "use", "id", id);
                CarFile got = b.app().car();
                yes(got.fits("另一种车机"), "没带上车机型号");
                eq(1L, got.all().stream().filter(x -> !x.guess).count());
                eq(r.mark(), got.all().stream().filter(x -> !x.guess).findFirst().orElseThrow().mark());
                yes(cars(p, "share", "name", " ").get("error").toString().contains("车型"), "没有名字也写了");
                a.quit();
                b.quit();
            });
            g.test("网上的：列出来，收一份，断网说得清", () -> {
                Map<String, String> w = new HashMap<>();
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                PageApi p = new PageApi(s.start());
                String none = Json.str(cars(p, "online"), "error", "");
                yes(none.contains("不能上网"), none);
                s.machine.repo = path -> { String x = w.get(path); if (x == null) throw new IOException("网上没有找到"); return x; };
                none = Json.str(cars(p, "online"), "error", "");
                yes(none.contains("没有找到"), none);
                w.put("cockpit/cars/index.json", Json.write(List.of(Json.map("id", "tank300-2024", "name", "坦克 300", "rev", 20270301, "models", List.of("noch sa8155_v35_p02")), Json.map("id", "../bad", "name", "坏的"), Json.map("id", CarShelf.FIRST, "name", "新的", "rev", 20270401))));
                w.put("cockpit/cars/tank300-2024.json", Json.write(Json.map("format", 1, "id", "tank300-2024", "name", "坦克 300", "rev", 20270301)));
                List<Object> l = Json.arr(cars(p, "online").get("list"));
                eq(2, l.size());
                eq(true, Json.obj(l.get(0)).get("fits"));
                eq(0, Json.obj(l.get(0)).get("had"));
                eq(s.app().car().rev, Json.obj(l.get(1)).get("had"));
                eq("tank300-2024", cars(p, "fetch", "id", "tank300-2024").get("id"));
                yes(ids(cars(p, "list")).contains("tank300-2024"), "没收下");
                yes(cars(p, "fetch", "id", "../x").get("error") != null, "路径跑出去了");
                s.quit();
            });
            g.test("换一份：车在走不让换；换了以后原来读到的都收回，日志重新接", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.driven = true;
                    f.log("PRO.1654907", "PRO", "broadcast 4259857,0 0 ;  ");
                    f.log("CLST.471108", "CLST", "[dealSingleTankFuelData][850]single tank Fuel data : 733, 0, 0, 124, 174");
                    Sim s = new Sim(tmp(), UiTests.SCREENS);
                    s.qnx(f);
                    s.onStart = c -> c.qnxLink(true);
                    Cockpit c = s.start();
                    PageApi p = new PageApi(c);
                    await("读到了", 8000, () -> "P".equals(c.truth.text(Sig.GEAR, c.pf.up())) && c.truth.num(Sig.FUEL, c.pf.up()) == 73.3);
                    Track t = c.track();
                    c.feed(Sig.SPEED, 30, "别处", 20);
                    yes(cars(p, "use", "id", CarShelf.OTHER).get("error").toString().contains("停好车"), "开着也换了");
                    eq(CarShelf.FIRST, c.car().id);
                    c.truth.drop(Sig.SPEED);
                    eq(CarShelf.OTHER, cars(p, "use", "id", CarShelf.OTHER).get("now"));
                    yes(c.track() != t && c.truth.last(Sig.FUEL) == null && c.live.get("fuel") == null, "旧的还在");
                    // 其他车型一条都没核对过：听得到，但不给画面
                    await("重新听到了", 8000, () -> heard(c, "fuel") > 0);
                    yes(Double.isNaN(c.truth.num(Sig.FUEL, c.pf.up())), "没核对过就给了画面");
                    Rule r = c.car().lines.stream().filter(x -> x.what == What.fuel && x.prog.equals("CLST")).findFirst().orElseThrow();
                    cars(p, "say", "id", r.mark());
                    await("核对过的给画面", 8000, () -> c.truth.num(Sig.FUEL, c.pf.up()) == 73.3);
                    // 又说不对：马上收回，以后听到也不给
                    cars(p, "say", "id", r.mark(), "on", false);
                    yes(Double.isNaN(c.truth.num(Sig.FUEL, c.pf.up())) && c.live.get("fuel") == null, "说了不对还在画面上");
                    await("又听到了", 8000, () -> heard(c, "fuel") > 0);
                    yes(Double.isNaN(c.truth.num(Sig.FUEL, c.pf.up())), "说了不对又给了画面");
                    // 自带的、核对过的也能说不对
                    cars(p, "use", "id", CarShelf.FIRST);
                    await("自带的直接给画面", 8000, () -> c.truth.num(Sig.FUEL, c.pf.up()) == 73.3);
                    for (Rule x : c.car().all()) if (x.what == What.fuel && !x.guess) cars(p, "say", "id", x.mark(), "on", false);
                    yes(!c.car().knows(false).contains(What.fuel.name) && c.car().knows(true).contains(What.fuel.name), "还当真");
                    await("听得到", 8000, () -> heard(c, "fuel") > 0);
                    yes(Double.isNaN(c.truth.num(Sig.FUEL, c.pf.up())), "说了不对还给画面");
                    yes(c.cars.told().toString().contains("，不对"), "报告里没有写");
                    s.quit();
                }
            });
            g.test("数据页：一样东西几个来源，各说多少、对不对得上", () -> {
                CarFile f = CarFile.read(Json.write(Json.map("format", 1, "id", "test-car", "name", "试车", "lines", List.of(
                        Json.map("what", "fuel", "prog", "CLST", "line", "Fuel data : {v}"), Json.map("what", "fuel", "prog", "HMI", "line", "fuel is {v}", "try", true),
                        Json.map("what", "lever", "prog", "PRO", "line", "gear = {v}", "map", Json.map("0", "P")), Json.map("what", "lever", "prog", "CLST", "line", "gear = {v}", "map", Json.map("0", "P", "1", "R"))))));
                Track t = new Track(f);
                Rule a = f.lines.get(0), b = f.lines.get(1), x = f.lines.get(2), y = f.lines.get(3);
                t.hit(a, 50, 50, 1000, false);
                t.hit(b, 51, 51, 1000, false);
                t.word(x, 0, "P", 1000, false);
                t.word(y, 1, "R", 1000, false);
                t.compare(1500);
                eq(0, t.same(b) + t.off(b));
                for (int i = 3; i < 13; i++) t.compare(i * 1000);
                eq(10, t.same(b));
                eq(10, t.off(y));
                // 一边变了，要等两边都稳住才比
                t.hit(b, 80, 80, 13000, false);
                t.compare(14000);
                eq(0, t.off(b));
                t.compare(15000);
                eq(1, t.off(b));
                List<Object> rows = t.rows(List.of(a));
                eq(2, rows.size());
                Map<String, Object> second = Json.obj(Json.arr(Json.obj(rows.get(1)).get("from")).get(1));
                eq("日志 HMI", second.get("at"));
                eq(null, second.get("use"));
                eq(true, Json.obj(Json.arr(Json.obj(rows.get(1)).get("from")).get(0)).get("use"));
                eq(true, second.get("try"));
                eq(80.0, second.get("mine"));
                eq(50.0, second.get("other"));
                String facts = Json.write(t.facts(16000));
                yes(facts.contains("\"fuel HMI ?\":\"2/1/80/80/51/80/"), facts);
                // 断过以后，以前听到的不拿来比
                t.forget(Rule.Kind.LOG);
                t.compare(20000);
                eq(1, t.off(b));
            });
        });
    }

    private static boolean said(Sim s, String what) {
        for (var l : s.app().box.after(0, 1000)) if (l.msg.contains(what)) return true;
        return false;
    }

    private static long heard(Cockpit c, String k) {
        long n = 0;
        for (Object o : c.heard()) if (k.equals(Json.obj(o).get("k"))) for (Object r : Json.arr(Json.obj(o).get("from"))) n += (long) Json.num(Json.obj(r), "n", 0);
        return n;
    }
}
