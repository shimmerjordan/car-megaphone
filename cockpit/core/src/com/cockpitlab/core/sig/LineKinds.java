package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.Rule;

import java.util.ArrayList;
import java.util.List;

/**
 * 一个程序的规则里，哪几条值得拿来对这一行。
 *
 * 一个程序写来写去就几十种行，同一种的只有数字和空格不一样。哪几条规则的字它都有，头一次见到时找一遍，以后照着用。
 * 坦克 400 的 avasSvr 一秒写三百多行，规则有二十几条，每行都一条条试的话，时间多半花在对不上的上面。
 */
final class LineKinds {
    private static final int ROOM = 512;

    private final List<Rule> rules = new ArrayList<Rule>();
    /** 每条规则固定的那几串字，去掉了数字和空格 */
    private final List<String[]> words = new ArrayList<String[]>();
    /** 见过的每一种，按算出来的号放。两种撞在一个位置上，就留新来的 */
    private final long[] keys = new long[ROOM];
    private final Object[] fits = new Object[ROOM];

    /** line 是规则里写的那一行的样子 */
    void add(Rule r, String line) {
        rules.add(r);
        words.add(bare(line.replaceAll("\\{[vabc]\\}|\\$$", "#"), 0).split("[#*]+"));
    }

    /** s 从 from 起，值得对一对的那几条，先后不变 */
    @SuppressWarnings("unchecked")
    List<Rule> of(String s, int from) {
        if (rules.isEmpty()) return rules;
        long h = 0;
        for (int i = from, n = s.length(); i < n; i++) { char c = s.charAt(i); if (word(c)) h = h * 1099511628211L + c; }
        int k = (int) (h ^ h >>> 32) & ROOM - 1;
        if (fits[k] == null || keys[k] != h) { keys[k] = h; fits[k] = find(bare(s, from)); }
        return (List<Rule>) fits[k];
    }

    private List<Rule> find(String s) {
        List<Rule> l = new ArrayList<Rule>();
        for (int i = 0; i < rules.size(); i++) {
            boolean all = true;
            for (String w : words.get(i)) all &= s.contains(w);
            if (all) l.add(rules.get(i));
        }
        return l;
    }

    private static boolean word(char c) { return c > '9' || c < '0' && c != ' '; }

    private static String bare(String s, int from) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < s.length(); i++) if (word(s.charAt(i))) b.append(s.charAt(i));
        return b.toString();
    }
}
