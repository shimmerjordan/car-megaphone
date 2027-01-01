package com.cockpitlab.core.sig;

/** 读不到数的时候说给人听的话，几处来源合用 */
final class Why {
    static final String REST = "没有画面要用，先歇着";

    /** 自己写的原因是中文，能直接给人看；系统的是英文，返回 null */
    static String own(Exception e) {
        String s = e.getMessage();
        for (int i = 0; s != null && i < s.length(); i++) if (s.charAt(i) >= 0x4e00 && s.charAt(i) <= 0x9fff) return s;
        return null;
    }

    private Why() { }
}
