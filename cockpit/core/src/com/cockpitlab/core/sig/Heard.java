package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.SongLine;

/**
 * 仪表日志里说的歌。自带的播放器在放什么会告诉仪表，放着的时候仪表程序一秒记一行，停着不记。看不到播放器、播放器报的数不对，就听它的。
 * 歌名只写在换歌的头一行，后面的空着；歌手和总长每行都有，对得上才是同一首。头一行的进度总写 0，不算。
 */
final class Heard {
    /** 放着的时候这么久没有新的一行，是断了；停着的过这么久当成没在放，和看播放器一样 */
    private static final long GONE = 5000, PAUSED = 5 * 60000;
    private String title = "", artist = "";
    private long all, pos, at;
    private boolean on, play;

    /** old 是刚接上时看的旧日志：只记歌名，停了多久说不准，不算在放 */
    void line(SongLine.Said x, long up, boolean old) {
        boolean head = !x.title.isEmpty();
        if (head) title = x.title;
        else if (!x.song || !x.artist.equals(artist) || x.all != all) title = "";
        artist = x.artist;
        all = x.all;
        pos = head && x.now == 0 ? -1 : x.now;
        if (!head || !x.song) play = x.play;
        at = up;
        on = x.song && !old;
    }

    /** 日志重新接了：放着的马上又会说，停着的说不准还在不在 */
    void again() { on &= play; }

    /** 现在说的这一首。没在放、断了是 null，歌名没听到是空的 */
    Song.Now now(long up) {
        if (!on || up - at > (play ? GONE : PAUSED)) return null;
        Song.Now n = new Song.Now();
        n.player = "仪表日志";
        n.keys = "歌名 歌手 时长 位置";
        n.title = title;
        n.artist = artist;
        n.dur = all;
        n.pos = pos;
        n.age = up - at;
        n.play = play;
        return n;
    }
}
