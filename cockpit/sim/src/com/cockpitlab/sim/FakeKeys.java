package com.cockpitlab.sim;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.sig.KeyFeed;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** 假的适配服务。回答的写法照实车：“26”“{1,0,0,0,-1,-1}”“-1”，没有的键是“<null>”。也能装成各种毛病 */
public final class FakeKeys implements Platform.Keys {
    /** 车现在的状况：键名 → 回答 */
    volatile UnaryOperator<String> car = k -> "<null>";
    /** ""正常，none 没有这个服务，other 是别的服务，deny 不让读，slow 不回答，dead 断了，odd 回答看不懂 */
    volatile String fault = "";
    /** 问到这几个键就报错，别的照答 */
    final Set<String> bad = ConcurrentHashMap.newKeySet();

    /** 问过哪些键，在哪条线程上问的；接过几次 */
    final List<String> asked = new CopyOnWriteArrayList<>();
    final Set<String> threads = ConcurrentHashMap.newKeySet();
    volatile int opens;
    /** 每问一句先告诉它问的是哪个键，接上的时候是空的 */
    volatile Consumer<String> before = k -> { };

    private void trouble() throws Exception {
        threads.add(Thread.currentThread().getName());
        String f = fault;
        if (f.equals("deny")) throw new SecurityException("not allowed");
        if (f.equals("dead")) throw new IOException("服务断开了");
        while (fault.equals("slow")) Thread.sleep(20);
    }

    @Override public void open() throws Exception {
        opens++;
        if (fault.equals("none")) throw new IOException(KeyFeed.NONE);
        if (fault.equals("other")) throw new IOException(KeyFeed.ODD + "com.example.IOther");
        before.accept("");
        trouble();
    }

    @Override public String get(String key) throws Exception {
        before.accept(key);
        asked.add(key);
        trouble();
        if (fault.equals("none")) throw new IOException("服务断开了");
        if (bad.contains(key)) throw new IllegalArgumentException("bad key");
        return fault.equals("odd") ? "{\"v\":\"?\"}" : car.apply(key);
    }
}
