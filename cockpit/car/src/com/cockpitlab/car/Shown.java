package com.cockpitlab.car;

import java.util.Map;

/** 投在一块副屏上的画面，不管它是网页画的还是旧办法画的。都在主线程上调用。 */
interface Shown {
    /** 收回，并把那块屏刷成全透明 */
    void close();

    /** 马上收回，不等刷屏 */
    void closeImmediate();

    /** 收回以后，已经刷干净、走掉了 */
    boolean over();

    /** 画面送不出去时返回原因，正常返回 null。每秒问一次 */
    String trouble();

    Map<String, Object> stats();

    interface Gone { void gone(); }
}
