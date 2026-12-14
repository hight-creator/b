package jp.bakusai.viewer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Background jobs: board list, thread (all posts), area boards, top areas, previous/next-thread chain. No Android classes. */
final class Worker {
    static final int LIST = 1, THREAD = 2, AREA = 3, CHAIN = 4, TOP = 5;

    static final class Job {
        int kind, mode;
        String url = "", tid = "", scope = "", area = "", cache = "";
        boolean[] known = new boolean[64];
        int gen;
    }

    static final class Result {
        int kind, err, status, added, total, missing, soft, mode;
        String tid = "", bpath = "", area = "", bname = "", diag = "", cache = "", blob;
    }

    interface Listener {
        void status(String s);
        void part(String tid);
    }

    static volatile int gen;
    static Store store;
    static Listener ls;

    static boolean cancelled(Job j) { return gen != j.gen; }

    static void nap(Job j, int ms) {
        while (ms > 0 && !cancelled(j)) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            ms -= 100;
        }
    }

    static void st(String s) { if (ls != null) ls.status(s); }

    /** GET with retries (the site sometimes answers with an error page or an empty page).
     *  kind 1 = thread page (must hold posts), 2 = board list (must hold thread links).
     *  null: status[0] == 0 no connection, != 200 HTTP error, == 200 page not valid. */
    static String fetchValid(Job j, String path, int kind, int tries, int[] status) {
        final int[] delay = {0, 1500, 3000, 5000, 8000, 8000};
        status[0] = 0;
        for (int a = 0; a < tries && a < 6; a++) {
            if (a > 0) nap(j, delay[a]);
            if (cancelled(j)) return null;
            Net.Resp r = Net.get(path);
            status[0] = r.status;
            if (r.html != null && r.status == 200) {
                boolean ok = true;
                if (kind == 1) ok = r.html.contains("itemprop=\"commentText\"") || r.html.contains("class=\"resbody");
                else if (kind == 2) ok = r.html.contains("/thr_res/");
                if (ok) return r.html;
            }
            if (r.status == 404 || r.status == 410) break;
        }
        return null;
    }

    static int errOf(int[] st) { return st[0] == 0 ? 1 : (st[0] != 200 ? 2 : 3); }

    static String getBid(String path) {
        int b = path.indexOf("bid=");
        if (b < 0) return null;
        b += 4;
        int e = b;
        while (e < path.length() && Character.isDigit(path.charAt(e))) e++;
        return e > b ? path.substring(b, e) : null;
    }

    /** "/thr_tl/.../bid=N/p=3/" -> base "/thr_tl/.../bid=N/", page 3 (0: no p=) */
    static int splitPage(String path, String[] base) {
        String s = path;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        int page = 0;
        int sl = s.lastIndexOf('/');
        if (sl >= 0 && s.startsWith("/p=", sl) && s.length() > sl + 3) {
            String d = s.substring(sl + 3);
            boolean ok = true;
            for (int i = 0; i < d.length(); i++) if (!Character.isDigit(d.charAt(i))) ok = false;
            if (ok) { page = Parser.atoi(d, 0); s = s.substring(0, sl); }
        }
        base[0] = s + "/";
        return page;
    }

    static int addUnique(List<Parser.Thr> dst, List<Parser.Thr> src) {
        HashSet<String> have = new HashSet<String>();
        for (Parser.Thr t : dst) have.add(t.tid);
        int n = 0;
        for (Parser.Thr t : src) if (have.add(t.tid)) { dst.add(t); n++; }
        return n;
    }

    // ------------------------------------------------------------ board list
    static final int LIST_PER = 30, LIST_PAGES = 7;

    /** URL with p=N: that page only. mode 0: pages 1..7 (about 200 threads; older ones loaded before stay behind them).
     *  mode 1: the next 7 pages after those already in the cache ("続き"). */
    static void doList(Job j, Result r) {
        r.cache = j.cache;
        r.mode = j.mode;
        String bid = getBid(j.url);
        if (bid == null) { r.err = 3; return; }
        String[] bb = new String[1];
        int single = splitPage(j.url, bb);
        String base = bb[0];
        List<Parser.Thr> old = new ArrayList<Parser.Thr>();
        if (single == 0) {
            String d = store.read(j.cache);
            if (d != null) old = Parser.tlDeserialize(d);
        }
        List<Parser.Thr> nl = new ArrayList<Parser.Thr>();
        int first = 1, last = 1, got = 0;
        boolean end = false;
        if (single > 0) first = last = single;
        else if (j.mode == 1) {
            if (old.isEmpty()) { first = 1; last = LIST_PAGES; }
            else { first = old.size() / LIST_PER + 1; last = first + LIST_PAGES - 1; }
        } else last = LIST_PAGES;
        int[] s = new int[1];
        for (int p = first; p <= last; p++) {
            if (cancelled(j)) break;
            String path = p == 1 ? base : base + "p=" + p + "/";
            String html = fetchValid(j, path, 2, p == first ? 4 : 2, s);
            if (html == null) {
                if (cancelled(j)) break;
                if (got == 0) {
                    r.err = errOf(s);
                    r.status = s[0];
                    if (p > 1 && j.mode == 1 && s[0] == 200) { r.err = 0; end = true; }
                } else if (s[0] == 200) end = true;
                else { r.soft = p; r.status = s[0]; }
                break;
            }
            List<Parser.Thr> pg = new ArrayList<Parser.Thr>();
            int n = Parser.parseThreads(html, bid, pg);
            if (r.bpath.length() == 0) {
                String c = Store.canonBoard(j.url);
                if (c != null) {
                    r.bpath = c;
                    String[] bi = Parser.parseBoardInfo(html, bid, true);
                    r.area = bi[0];
                    r.bname = bi[1];
                }
            }
            if (n == 0) {
                if (got == 0 && !(j.mode == 1 && p > 1)) r.err = 3; else end = true;
                break;
            }
            got++;
            int fresh = addUnique(nl, pg);
            st("一覧を取得中… " + (p - first + 1) + "/" + (last - first + 1) + "ページ (" + nl.size() + "件)");
            if (j.mode == 1 && fresh == 0) { end = true; break; }
            if (p < last) nap(j, 500);
        }
        if (r.err != 0 || (got == 0 && !end)) return;
        List<Parser.Thr> out = new ArrayList<Parser.Thr>();
        if (single > 0) out = nl;
        else if (j.mode == 1) { addUnique(out, old); addUnique(out, nl); }
        else {
            List<Parser.Thr> keep = new ArrayList<Parser.Thr>(nl.subList(0, Math.min(200, nl.size())));
            addUnique(out, keep);
            addUnique(out, old);
        }
        r.missing = end ? 1 : 0;
        r.total = r.added = out.size();
        store.write(j.cache, Parser.tlSerialize(out));
    }

    // ------------------------------------------------------------ thread: every post
    static void doThread(Job j, Result r) {
        r.tid = j.tid;
        Store.Log lg = store.logLoad(j.tid);
        boolean refetch = j.mode == 1;
        boolean hadLog = !lg.posts.isEmpty();
        List<Parser.Post> old = null;
        if (refetch) { old = lg.posts; lg.posts = new ArrayList<Parser.Post>(); }
        HashSet<Integer> have = new HashSet<Integer>();
        for (Parser.Post p : lg.posts) have.add(p.num);
        int addedTotal = 0, fetched = 0, fails = 0, missing = 0;
        boolean hard = false;
        int[] s = new int[1];
        /* pages that cannot be read are retried at once; what is still missing after a pass is fetched again in the
           next pass (at most 3), because pages shift while new posts arrive */
        for (int pass = 0; pass < 3 && !cancelled(j) && !hard; pass++) {
            int total = 0, per = 50, prevMin = 1 << 30, consec = 0, addedPass = 0;
            boolean refetchNow = refetch && pass == 0;
            fails = 0;
            for (int p = 1; p <= 3000; p++) {
                if (cancelled(j)) break;
                if (p > 1 && total > 0) {
                    int hi = total - per * (p - 1);
                    if (hi < 1) break;
                    int lo = Math.max(1, hi - per + 1);
                    if (!refetchNow) {
                        boolean all = true;
                        for (int k = lo; k <= hi; k++) if (!have.contains(k)) { all = false; break; }
                        if (all) continue;
                    }
                }
                String html = fetchValid(j, "/thr_res/" + j.scope + "/tid=" + j.tid + "/p=" + p + "/tp=1/", 1, p == 1 ? 5 : 4, s);
                if (html == null) {
                    if (cancelled(j)) break;
                    if (p == 1) { r.err = errOf(s); r.status = s[0]; hard = true; break; }
                    if (s[0] == 200 && total == 0) break;
                    fails++;
                    if (total == 0 || ++consec >= 3) break;
                    continue;
                }
                consec = 0;
                Parser.PostsResult pr = Parser.parsePosts(html);
                int n = pr.posts.size();
                if (n > 0 && r.bpath.length() == 0) {
                    String c = Store.canonBoard(j.scope);
                    String bid = getBid(j.scope);
                    if (c != null && bid != null) {
                        r.bpath = c;
                        String[] bi = Parser.parseBoardInfo(html, bid, false);
                        r.area = bi[0];
                        r.bname = bi[1];
                    }
                }
                if (n > 0 && p == 1) {
                    Parser.Link[] l = Parser.parseThreadLinks(html);
                    store.linkSave(j.tid, l[0], l[1]);
                }
                if (n == 0) {
                    if (p == 1) { r.err = 3; hard = true; } else fails++;
                    break;
                }
                if (pr.total > 0) lg.total = pr.total;
                if (p == 1) {
                    if (pr.total > 0) total = pr.total;
                    if (total > n && n >= 10) per = n;
                }
                if (pr.title.length() > 0) lg.title = pr.title;
                int pmin = 1 << 30;
                for (Parser.Post po : pr.posts) { if (po.num < pmin) pmin = po.num; have.add(po.num); }
                int ad = Parser.plMerge(lg.posts, pr.posts);
                addedTotal += ad;
                addedPass += ad;
                fetched++;
                if (total > 0) st("取得中… " + p + "/" + ((total + per - 1) / per) + "ページ (新規 " + addedTotal + "件)" + (pass > 0 ? " [取りこぼし確認]" : ""));
                else st("取得中… " + p + "ページ目 (新規 " + addedTotal + "件)");
                if (p == 1 && pass == 0 && !hadLog && !cancelled(j)) {
                    store.logSave(j.tid, lg);
                    if (ls != null) ls.part(j.tid);
                } else if (fetched % 20 == 0) store.logSave(j.tid, lg);
                if (pmin <= 1) break;
                if (total == 0 && pmin >= prevMin) break;
                prevMin = pmin;
                nap(j, 600);
            }
            missing = countMissing(lg);
            if (missing == 0 || cancelled(j) || hard) break;
            if (!(fails > 0 || addedPass > 0)) break;
            nap(j, 1500);
        }
        if (refetch && old != null) Parser.plMerge(lg.posts, old);
        r.total = lg.total;
        r.missing = countMissing(lg);
        r.soft = fails;
        if (!lg.posts.isEmpty()) store.logSave(j.tid, lg);
        r.added = addedTotal;
    }

    static int countMissing(Store.Log lg) {
        if (lg.total <= 0) return 0;
        int present = 0;
        for (Parser.Post p : lg.posts) if (p.num >= 1 && p.num <= lg.total) present++;
        return Math.max(0, lg.total - present);
    }

    // ------------------------------------------------------------ area / top
    /** boards of an area: "scope\tname" lines and "@acode\tname" lines for neighbouring areas */
    static void doArea(Job j, Result r) {
        int a = j.scope.indexOf("acode=");
        if (a < 0) { r.err = 3; return; }
        String ac = "";
        for (int i = a + 6; i < j.scope.length() && Character.isDigit(j.scope.charAt(i)); i++) ac += j.scope.charAt(i);
        if (ac.length() == 0) { r.err = 3; return; }
        r.area = j.area;
        List<Parser.AreaBoard> abl = new ArrayList<Parser.AreaBoard>();
        List<Parser.AreaLink> all = new ArrayList<Parser.AreaLink>();
        String[] kinds = {"areamenu", "areamain"};
        int ok = 0, lasterr = 0, laststatus = 0;
        for (int i = 0; i < 2; i++) {
            if (cancelled(j)) break;
            Net.Resp rp = Net.get("/" + kinds[i] + "/acode=" + ac + "/");
            if (rp.html == null) lasterr = 1;
            else if (rp.status != 200) { lasterr = 2; laststatus = rp.status; }
            else {
                ok++;
                for (Parser.AreaBoard b : Parser.parseAreaBoards(rp.html, ac)) {
                    boolean dup = false;
                    for (Parser.AreaBoard x : abl) if (x.scope.equals(b.scope)) { dup = true; if (x.name.length() == 0) x.name = b.name; }
                    if (!dup) abl.add(b);
                }
                all.addAll(Parser.parseAreaLinks(rp.html));
            }
            if (i == 0) nap(j, 600);
        }
        if (abl.isEmpty() && all.isEmpty()) {
            r.err = ok > 0 ? 3 : (lasterr != 0 ? lasterr : 3);
            r.status = laststatus;
            return;
        }
        StringBuilder b = new StringBuilder();
        for (Parser.AreaLink x : all) b.append('@').append(x.acode).append('\t').append(x.name).append('\n');
        for (Parser.AreaBoard x : abl) b.append(x.scope).append('\t').append(x.name.replace('\t', ' ').replace('\n', ' ')).append('\n');
        r.blob = b.toString();
        r.added = abl.size();
    }

    /** every area: the top page plus the title of /areamenu/acode=1..40/ pages */
    static void doTop(Job j, Result r) {
        StringBuilder b = new StringBuilder();
        int found = 0, topfail = 0;
        Net.Resp t = Net.get("/");
        if (t.html == null) topfail = 1;
        else if (t.status != 200) { topfail = 2; r.status = t.status; }
        else for (Parser.AreaLink x : Parser.parseAreaLinks(t.html)) { b.append('@').append(x.acode).append('\t').append(x.name).append('\n'); found++; }
        int fails = 0, probed = 0;
        for (int ac = 1; ac <= 40 && !cancelled(j); ac++) {
            if (ac < 64 && j.known[ac]) continue;
            nap(j, 400);
            st("地域を探索中… " + ac + "/40 (見つかった地域 " + found + "件)");
            Net.Resp h = Net.get("/areamenu/acode=" + ac + "/");
            if (h.html == null) { if (++fails >= 3) break; continue; }
            fails = 0;
            probed++;
            if (h.status == 200) {
                String nm = Parser.parseAreaTitle(h.html);
                if (nm.length() > 0) { b.append('@').append(ac).append('\t').append(nm).append('\n'); found++; }
            }
        }
        if (b.length() == 0) { r.err = (topfail != 0 && probed == 0) ? topfail : 3; return; }
        r.blob = b.toString();
        r.added = found;
    }

    // ------------------------------------------------------------ 過去ログ chain
    static int fetchLinks(Job j, String scope, String tid, Parser.Link[] out, String[] title, int[] status, String[] diag) {
        String path = "/thr_res/" + scope + "/tid=" + tid + "/p=1/tp=1/";
        diag[0] = path;
        String html = fetchValid(j, path, 1, 5, status);
        out[0] = new Parser.Link();
        out[1] = new Parser.Link();
        if (html == null) return errOf(status);
        Parser.Link[] l = Parser.parseThreadLinks(html);
        out[0] = l[0];
        out[1] = l[1];
        if (title != null) title[0] = Parser.ogTitle(html);
        store.linkSave(tid, l[0], l[1]);
        return 0;
    }

    static final int CHAIN_MAX = 3000;

    static void doChain(Job j, Result r) {
        r.tid = j.tid;
        List<Parser.Link> nv = new ArrayList<Parser.Link>(), pvv = new ArrayList<Parser.Link>();
        int softErr = 0, softStatus = 0;
        String softDiag = "";
        String curTitle = j.url;
        Parser.Link[] cur = store.linkLoad(j.tid);
        int[] s = new int[1];
        String[] dg = new String[1];
        if (!cur[0].ok() && !cur[1].ok()) {
            String[] tt = new String[1];
            int e = fetchLinks(j, j.scope, j.tid, cur, tt, s, dg);
            r.diag = dg[0];
            if (e != 0) { r.err = e; r.status = s[0]; return; }
            if (curTitle.length() == 0 && tt[0] != null) curTitle = tt[0];
        }
        for (int dir = 0; dir < 2 && softErr == 0; dir++) {
            Parser.Link t = dir == 1 ? cur[0] : cur[1];
            List<Parser.Link> v = dir == 1 ? pvv : nv;
            HashSet<String> seen = new HashSet<String>();
            while (t.ok() && v.size() < CHAIN_MAX && !cancelled(j) && !t.tid.equals(j.tid) && seen.add(t.tid)) {
                v.add(t);
                st("過去ログを探索中… 新しい側 " + nv.size() + "件 / 古い側 " + pvv.size() + "件");
                Parser.Link[] l = store.linkLoad(t.tid);
                boolean net = false;
                if (!(dir == 0 ? l[1].ok() : l[0].ok())) {
                    net = true;
                    int e = fetchLinks(j, t.scope, t.tid, l, null, s, dg);
                    if (e != 0) { softErr = e; softStatus = s[0]; softDiag = dg[0]; break; }
                }
                if (net) nap(j, 600);
                t = dir == 0 ? l[1] : l[0];
            }
        }
        if (softErr != 0) { r.missing = softErr; r.status = softStatus; r.diag = softDiag; }
        StringBuilder b = new StringBuilder();
        for (int i = nv.size() - 1; i >= 0; i--) line(b, nv.get(i).tid, nv.get(i).scope, nv.get(i).title);
        line(b, j.tid, j.scope, curTitle);
        for (Parser.Link l : pvv) line(b, l.tid, l.scope, l.title);
        r.blob = b.toString();
        r.added = nv.size() + 1 + pvv.size();
        if (!cancelled(j)) store.write(Store.chainName(j.tid), r.blob);
    }

    static void line(StringBuilder b, String tid, String scope, String title) {
        b.append(tid).append('\t').append(scope).append('\t').append(title.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')).append('\n');
    }

    static Result run(Job j) {
        Result r = new Result();
        r.kind = j.kind;
        try {
            if (j.kind == LIST) doList(j, r);
            else if (j.kind == AREA) doArea(j, r);
            else if (j.kind == TOP) doTop(j, r);
            else if (j.kind == CHAIN) doChain(j, r);
            else doThread(j, r);
        } catch (RuntimeException e) {
            r.err = 3;
            r.diag = String.valueOf(e);
        } catch (OutOfMemoryError e) {
            r.err = 3;
            r.diag = "memory";
        }
        return r;
    }
}
