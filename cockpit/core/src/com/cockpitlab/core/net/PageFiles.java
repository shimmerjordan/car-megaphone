package com.cockpitlab.core.net;

import com.cockpitlab.core.sig.Song;
import com.cockpitlab.core.theme.MediaBox;

import java.io.File;

/** 网页要的图片、视频、车型在哪个文件里。车机、手机、仿真器都问它；别的地址一律没有。 */
public final class PageFiles {
    /** home 是应用自己的文件夹，path 是网页写的地址，已经解码。没有这样东西返回 null */
    public static File find(File home, String path) {
        File dir = new File(home, "garage"), f;
        if (path.equals("/photo") || path.equals("/wrap") || path.matches("/cars/[a-z0-9-]{1,32}/(model\\.bin|template\\.json)")) f = new File(dir, path.substring(1));
        else if (path.equals("/cover")) f = Song.coverFile(home);
        else if (path.startsWith("/media/") && MediaBox.okName(path.substring(7))) f = new File(new File(dir, "media"), path.substring(7));
        else return null;
        return f.isFile() ? f : null;
    }

    /** 自选背景、封面、车衣存的时候不带后缀 */
    public static String type(String path) {
        if (path.equals("/photo") || path.equals("/cover") || path.startsWith("/cam/")) return "image/jpeg";
        if (path.equals("/wrap")) return "image/webp";
        String e = path.substring(path.lastIndexOf('.') + 1);
        return e.equals("html") ? "text/html" : e.equals("js") ? "text/javascript" : e.equals("css") ? "text/css" : e.equals("json") ? "application/json" : e.equals("woff2") ? "font/woff2" : MediaBox.mimeOf(path);
    }

    private PageFiles() { }
}
