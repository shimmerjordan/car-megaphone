package com.cockpitlab.sim;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 车型档案：有几块屏、各是什么规格，以及这些信息有几分可信。 */
final class Profile {
    static final class Panel {
        Platform.Screen screen;
        /** cluster、hud、center */
        String role;
        /** 这一条是实测、别人实测，还是假设 */
        String basis;
        /** 压在原厂画面下面，投上去也看不见 */
        boolean under;
    }

    String id, name, note;
    final List<Panel> panels = new ArrayList<>();

    static Profile load(File f) throws IOException {
        Map<String, Object> m = Json.parseObj(Prefs.read(f));
        Profile p = new Profile();
        p.id = f.getName().replace(".json", "");
        p.name = Json.str(m, "name", p.id);
        p.note = Json.str(m, "note", "");
        for (Object o : Json.arr(m.get("screens"))) {
            Map<String, Object> s = Json.obj(o);
            Panel k = new Panel();
            k.role = Json.str(s, "role", "center");
            k.basis = Json.str(s, "basis", "假设");
            k.under = Json.bool(s, "under", false);
            k.screen = new Platform.Screen((int) Json.num(s, "id", 0), Json.str(s, "name", "屏"), (int) Json.num(s, "w", 1920),
                    (int) Json.num(s, "h", 720), (int) Json.num(s, "dpi", 160), k.role.equals("center"), !k.role.equals("center"));
            p.panels.add(k);
        }
        return p;
    }

    static List<Profile> all(File dir) throws IOException {
        List<Profile> a = new ArrayList<>();
        File[] f = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (f == null || f.length == 0) throw new IOException("没有车型档案：" + dir);
        java.util.Arrays.sort(f);
        for (File x : f) a.add(load(x));
        // 坦克400 排在最前
        a.sort((x, y) -> Boolean.compare(y.id.equals("tank400"), x.id.equals("tank400")));
        return a;
    }

    Panel first(String role) {
        for (Panel p : panels) if (p.role.equals(role) && !p.under) return p;
        return null;
    }
}
