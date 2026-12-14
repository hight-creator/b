package jp.bakusai.viewer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Files of the app (logs, links, lists, history, boards, settings). Everything is plain text in one folder. */
final class Store {
    static final class Board { String path = "", area = "", name = ""; }
    static final class Area { int acode; String name = ""; }
    static final class Log { List<Parser.Post> posts = new ArrayList<Parser.Post>(); String title = ""; int total; }

    final File dir;
    final List<Board> boards = new ArrayList<Board>();
    final List<Area> areas = new ArrayList<Area>();

    Store(File base) {
        dir = new File(base, "bakusai_log");
        dir.mkdirs();
    }

    // ------------------------------------------------------------ raw files
    synchronized String read(String name) {
        File f = new File(dir, name);
        if (!f.isFile()) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.min(f.length() + 16, 1 << 28));
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (IOException e) {
            return null;
        }
    }

    synchronized boolean write(String name, String data) {
        File tmp = new File(dir, name + ".tmp");
        File dst = new File(dir, name);
        try {
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(data.getBytes("UTF-8"));
            o.close();
            if (dst.exists()) dst.delete();
            return tmp.renameTo(dst);
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
    }

    boolean exists(String name) { return new File(dir, name).isFile(); }
    boolean delete(String name) { return new File(dir, name).delete(); }

    int deleteMatching(String prefix, String suffix) {
        int n = 0;
        String[] l = dir.list();
        if (l == null) return 0;
        for (String s : l) if (s.startsWith(prefix) && s.endsWith(suffix) && new File(dir, s).delete()) n++;
        return n;
    }

    // ------------------------------------------------------------ thread logs
    static String logName(String tid) { return "thr_" + tid + ".log"; }
    static String lnkName(String tid) { return "thr_" + tid + ".lnk"; }
    static String chainName(String tid) { return "chain_" + tid + ".txt"; }

    boolean logExists(String tid) { return exists(logName(tid)); }

    Log logLoad(String tid) {
        Log lg = new Log();
        String d = read(logName(tid));
        if (d == null) return lg;
        Parser.LogData ld = Parser.plDeserialize(d);
        lg.posts = ld.posts;
        lg.title = ld.title;
        lg.total = ld.total;
        Collections.sort(lg.posts, Parser.POST_CMP);
        return lg;
    }

    void logSave(String tid, Log lg) { write(logName(tid), Parser.plSerialize(lg.posts, lg.title, lg.total)); }

    /** {prev, next} sidecar written while the thread itself is fetched */
    Parser.Link[] linkLoad(String tid) {
        Parser.Link[] r = {new Parser.Link(), new Parser.Link()};
        String d = read(lnkName(tid));
        if (d == null) return r;
        for (String line : d.split("\n")) {
            String[] f = line.split("\t", 4);
            if (f.length < 4) continue;
            Parser.Link l = new Parser.Link();
            l.tid = f[1]; l.scope = f[2]; l.title = f[3];
            if (f[0].equals("prev")) r[0] = l; else if (f[0].equals("next")) r[1] = l;
        }
        return r;
    }

    void linkSave(String tid, Parser.Link pv, Parser.Link nx) {
        StringBuilder b = new StringBuilder();
        Parser.Link[] l = {pv, nx};
        String[] nm = {"prev", "next"};
        for (int i = 0; i < 2; i++) {
            if (!l[i].ok()) continue;
            b.append(nm[i]).append('\t').append(l[i].tid).append('\t').append(l[i].scope).append('\t')
                    .append(l[i].title.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')).append('\n');
        }
        write(lnkName(tid), b.toString());
    }

    // ------------------------------------------------------------ history: "tid\tscope\ttitle", newest first
    synchronized void histAdd(String tid, String scope, String title) {
        StringBuilder b = new StringBuilder();
        b.append(tid).append('\t').append(scope).append('\t').append(title.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')).append('\n');
        String old = read("history.txt");
        int n = 1;
        if (old != null) {
            for (String line : old.split("\n")) {
                if (line.length() == 0 || line.startsWith(tid + "\t")) continue;
                b.append(line).append('\n');
                if (++n >= 1000) break;
            }
        }
        write("history.txt", b.toString());
    }

    String histRead() { return read("history.txt"); }

    // ------------------------------------------------------------ settings
    boolean sortSaved() {
        String s = read("settings.txt");
        return s != null && s.contains("sort=1");
    }

    void setSortSaved(boolean v) { write("settings.txt", v ? "sort=1\n" : "sort=0\n"); }

    // ------------------------------------------------------------ boards / areas registry
    static String canonBoard(String in) {
        String s = in;
        int t = s.indexOf("/thr_tl/");
        if (t >= 0) s = s.substring(t + 8);
        else if (s.startsWith("/")) return null;
        int b = s.indexOf("bid=");
        if (b < 0) return null;
        int e = b + 4;
        while (e < s.length() && s.charAt(e) >= '0' && s.charAt(e) <= '9') e++;
        if (e == b + 4) return null;
        return "/thr_tl/" + s.substring(0, e) + "/";
    }

    static int pathNum(String path, String key) {
        int p = path.indexOf(key);
        return p < 0 ? 0 : Parser.atoi(path, p + key.length());
    }

    static String cleanField(String s) { return s.replace('\t', ' ').replace('\r', ' ').replace('\n', ' '); }

    int boardFind(String canon) {
        for (int i = 0; i < boards.size(); i++) if (boards.get(i).path.equals(canon)) return i;
        return -1;
    }

    int areaFind(int acode) {
        for (int i = 0; i < areas.size(); i++) if (areas.get(i).acode == acode) return i;
        return -1;
    }

    /** weak: only fills an empty name or extends it ("南関東" -> "南関東版"). returns true when something changed */
    boolean areaRegister(int acode, String name, boolean weak) {
        if (acode < 1 || acode > 999) return false;
        boolean ch = false;
        int i = areaFind(acode);
        if (i < 0) {
            Area a = new Area();
            a.acode = acode;
            areas.add(a);
            i = areas.size() - 1;
            ch = true;
        }
        if (name != null && name.length() > 0) {
            String tmp = cleanField(name);
            Area a = areas.get(i);
            int ol = a.name.length(), nl = tmp.length();
            boolean ok = ol == 0 || (weak ? (nl > ol && tmp.startsWith(a.name)) : true);
            if (ok && !tmp.equals(a.name)) { a.name = tmp; ch = true; }
        }
        return ch;
    }

    /** returns {index, changed(0/1)} */
    int[] boardRegister(String canon, String area, String name, boolean weak) {
        boolean ch = false;
        int idx = boardFind(canon);
        if (idx < 0) {
            Board nb = new Board();
            nb.path = cleanField(canon);
            int b = canon.indexOf("bid=");
            String fb = "bid=" + (b >= 0 ? canon.substring(b + 4) : "?");
            int sl = fb.indexOf('/');
            if (sl >= 0) fb = fb.substring(0, sl);
            nb.name = cleanField(fb);
            boards.add(nb);
            idx = boards.size() - 1;
            ch = true;
        }
        Board bd = boards.get(idx);
        if (area != null && area.length() > 0 && (!weak || bd.area.length() == 0)) {
            String t = cleanField(area);
            if (!t.equals(bd.area)) { bd.area = t; ch = true; }
        }
        if (name != null && name.length() > 0 && (!weak || bd.name.length() == 0 || bd.name.startsWith("bid="))) {
            String t = cleanField(name);
            if (!t.equals(bd.name)) { bd.name = t; ch = true; }
        }
        if (areaRegister(pathNum(bd.path, "acode="), bd.area, weak)) ch = true;
        return new int[] {idx, ch ? 1 : 0};
    }

    void boardsSave() {
        StringBuilder b = new StringBuilder();
        for (Board x : boards) b.append(x.path).append('\t').append(x.area).append('\t').append(x.name).append('\n');
        write("boards.txt", b.toString());
        StringBuilder a = new StringBuilder();
        for (Area x : areas) a.append(x.acode).append('\t').append(x.name).append('\n');
        write("areas.txt", a.toString());
    }

    void boardsLoad() {
        String d = read("areas.txt");
        if (d != null) for (String line : d.split("\n")) {
            int t = line.indexOf('\t');
            if (t > 0) areaRegister(Parser.atoi(line, 0), line.substring(t + 1), false);
        }
        d = read("boards.txt");
        if (d != null) for (String line : d.split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length < 3) continue;
            String c = canonBoard(f[0]);
            if (c != null) boardRegister(c, f[1], f[2], false);
        }
        /* areas seen on the site itself, so they are listed from the first start */
        boolean ch = false;
        ch |= areaRegister(3, "東京版", true);
        ch |= areaRegister(7, "大阪版", true);
        ch |= areaRegister(10, "北部九州版", true);
        ch |= areaRegister(15, "北関東版", true);
        ch |= areaRegister(17, "南関東版", true);
        if (ch) boardsSave();
    }

    /** boards ordered like the site: area, category (ctgid), board id */
    List<Integer> boardOrder() {
        List<Integer> o = new ArrayList<Integer>();
        for (int i = 0; i < boards.size(); i++) o.add(i);
        Collections.sort(o, new Comparator<Integer>() {
            public int compare(Integer x, Integer y) {
                String a = boards.get(x).path, b = boards.get(y).path;
                int d = pathNum(a, "acode=") - pathNum(b, "acode=");
                if (d != 0) return d;
                d = pathNum(a, "ctgid=") - pathNum(b, "ctgid=");
                if (d != 0) return d;
                return pathNum(a, "bid=") - pathNum(b, "bid=");
            }
        });
        return o;
    }

    static String hashName(String path) {
        int h = 5381;
        for (int i = 0; i < path.length(); i++) h = h * 33 + path.charAt(i);
        return String.format("board_%08x.tl", h);
    }
}
