package jp.bakusai.viewer;

import java.util.ArrayList;
import java.util.List;

/** HTML -> data. String search only (no DOM); a port of the Windows version's parser. No Android classes. */
final class Parser {
    static final class Post { int num; String time = ""; String name = ""; String body = ""; }
    static final class Thr { String tid = "", scope = "", title = ""; int replies = -1; }
    static final class Link { String tid = "", scope = "", title = ""; boolean ok() { return tid.length() > 0; } }
    static final class AreaBoard { String scope = "", name = ""; }
    static final class AreaLink { int acode; String name = ""; }
    static final class Crumb { String name = "", href = ""; }
    static final class PostsResult { final List<Post> posts = new ArrayList<Post>(); int total; String title = ""; }
    static final class LogData { final List<Post> posts = new ArrayList<Post>(); String title = ""; int total; }

    // ------------------------------------------------------------ helpers
    /** bounded indexOf: needle must lie completely in [from, end) */
    static int f(String s, String nd, int from, int end) {
        int n = nd.length();
        if (end > s.length()) end = s.length();
        if (from < 0) from = 0;
        int last = end - n;
        char c0 = nd.charAt(0);
        for (int i = from; i <= last; i++) {
            if (s.charAt(i) == c0 && s.startsWith(nd, i)) return i;
        }
        return -1;
    }

    static int ch(String s, char c, int from, int end) {
        if (end > s.length()) end = s.length();
        for (int i = from; i < end; i++) if (s.charAt(i) == c) return i;
        return -1;
    }

    static int atoi(String s, int from) {
        int v = 0, i = from, n = 0;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9' && n < 9) { v = v * 10 + (s.charAt(i) - '0'); i++; n++; }
        return v;
    }

    static int tagEnd(String s, int p, int e) {
        char quote = 0;
        for (int q = p; q < e; q++) {
            char c = s.charAt(q);
            if (quote != 0) { if (c == quote) quote = 0; }
            else if (c == '"' || c == '\'') quote = c;
            else if (c == '>') return q;
        }
        return -1;
    }

    static boolean tagIs(String s, int t, int q, String name) {
        int n = name.length();
        if (q - t < n) return false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(t + i);
            if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
            if (c != name.charAt(i)) return false;
        }
        if (q - t == n) return true;
        char c = s.charAt(t + n);
        return c == ' ' || c == '/' || c == '\t' || c == '\r' || c == '\n';
    }

    /** p at '&'. returns code point or -1; used[0] = chars consumed */
    static int decodeEntity(String s, int p, int e, int[] used) {
        int semi = -1;
        for (int q = p + 1; q < e && q < p + 12; q++) if (s.charAt(q) == ';') { semi = q; break; }
        if (semi < 0) return -1;
        String nm = s.substring(p + 1, semi);
        used[0] = semi - p + 1;
        if (nm.equals("amp")) return '&';
        if (nm.equals("lt")) return '<';
        if (nm.equals("gt")) return '>';
        if (nm.equals("quot")) return '"';
        if (nm.equals("apos")) return '\'';
        if (nm.equals("nbsp")) return ' ';
        int n = nm.length();
        if (n >= 2 && nm.charAt(0) == '#') {
            long cp = 0;
            if (nm.charAt(1) == 'x' || nm.charAt(1) == 'X') {
                for (int i = 2; i < n; i++) {
                    int d = Character.digit(nm.charAt(i), 16);
                    if (d < 0) return -1;
                    cp = cp * 16 + d;
                    if (cp > 0x10FFFF) return -1;
                }
            } else {
                for (int i = 1; i < n; i++) {
                    char c = nm.charAt(i);
                    if (c < '0' || c > '9') return -1;
                    cp = cp * 10 + (c - '0');
                    if (cp > 0x10FFFF) return -1;
                }
            }
            if (cp == 0 || !Character.isValidCodePoint((int) cp)) return -1;
            return (int) cp;
        }
        return -1;
    }

    static String htmlToText(String s, int from, int e) {
        StringBuilder o = new StringBuilder(Math.max(16, e - from));
        int[] used = new int[1];
        int p = from;
        while (p < e) {
            char c = s.charAt(p);
            if (c == '<') {
                int q = tagEnd(s, p + 1, e);
                if (q < 0) break;
                int t = p + 1;
                if (tagIs(s, t, q, "br")) {
                    o.append('\n');
                } else if (tagIs(s, t, q, "img")) {
                    int src = f(s, "src=\"", t, q);
                    if (src >= 0) {
                        src += 5;
                        int se = ch(s, '"', src, q);
                        if (se >= 0) o.append("[img:").append(s, src, se).append(']');
                    }
                }
                p = q + 1;
                continue;
            }
            if (c == '\r' || c == '\n') { p++; continue; }
            if (c == '&') {
                int cp = decodeEntity(s, p, e, used);
                if (cp >= 0) { o.appendCodePoint(cp); p += used[0]; continue; }
            }
            o.append(c);
            p++;
        }
        int st = 0, n = o.length();
        while (st < n && (o.charAt(st) == ' ' || o.charAt(st) == '\n' || o.charAt(st) == '\t')) st++;
        while (n > st && (o.charAt(n - 1) == ' ' || o.charAt(n - 1) == '\n' || o.charAt(n - 1) == '\t')) n--;
        return o.substring(st, n);
    }

    static String clean(String s) {
        StringBuilder w = new StringBuilder();
        for (int r = 0; r < s.length(); ) {
            if (s.startsWith("[img:", r)) {
                int e = s.indexOf(']', r);
                if (e >= 0) { r = e + 1; continue; }
            }
            char c = s.charAt(r);
            w.append(c == '\n' || c == '\t' || c == '\r' ? ' ' : c);
            r++;
        }
        int st = 0, n = w.length();
        while (st < n && w.charAt(st) == ' ') st++;
        while (n > st && w.charAt(n - 1) == ' ') n--;
        return w.substring(st, n);
    }

    // ------------------------------------------------------------ thread page
    static String ogTitle(String html) {
        String lit = "property=\"og:title\" content=\"";
        int end = html.length();
        int m = f(html, lit, 0, end);
        if (m < 0) return "";
        m += lit.length();
        int q = ch(html, '"', m, end);
        return q < 0 ? "" : htmlToText(html, m, q);
    }

    static PostsResult parsePosts(String html) {
        PostsResult r = new PostsResult();
        int end = html.length();
        r.title = ogTitle(html);
        int ts = f(html, "<title>", 0, end);
        int te = ts >= 0 ? f(html, "</title>", ts, end) : -1;
        if (ts >= 0 && te >= 0) {
            int rr = f(html, "レス", ts, te); /* レス */
            if (rr >= 0) {
                int d = rr;
                while (d > ts && html.charAt(d - 1) >= '0' && html.charAt(d - 1) <= '9') d--;
                if (d < rr) r.total = atoi(html, d);
            }
        }
        final String MARK = "class=\"article res_list_article";
        int p = f(html, MARK, 0, end);
        while (p >= 0) {
            int nx = f(html, MARK, p + 10, end);
            int be = nx >= 0 ? nx : end;
            int id = f(html, "id=\"res", p, be);
            int num = id >= 0 ? atoi(html, id + 7) : 0;
            int bs = f(html, "itemprop=\"commentText\">", p, be);
            int bend = -1;
            if (bs >= 0) {
                bs += 23;
                bend = f(html, "</div><br><div class=\"clear\">", bs, be);
                if (bend < 0) bend = be;
            } else {
                int rb = f(html, "class=\"resbody", p, be);
                int gt = rb >= 0 ? ch(html, '>', rb, be) : -1;
                if (gt >= 0) {
                    bs = gt + 1;
                    bend = f(html, "</span>", bs, be);
                    if (bend < 0) bend = f(html, "</dd>", bs, be);
                    if (bend < 0) bend = be;
                }
            }
            if (num > 0 && bs >= 0) {
                Post po = new Post();
                po.num = num;
                int tm = f(html, "itemprop=\"commentTime\">", p, be);
                if (tm >= 0) {
                    tm += 23;
                    StringBuilder t = new StringBuilder();
                    int k = 0;
                    while (tm + k < be && html.charAt(tm + k) != '<' && k < 23) {
                        char c = html.charAt(tm + k);
                        t.append(c == '\t' ? ' ' : c);
                        k++;
                    }
                    po.time = t.toString();
                }
                po.body = htmlToText(html, bs, bend);
                int nm = f(html, "<dd class=\"name\">", bend, be);
                if (nm >= 0) {
                    nm += 17;
                    int ne = f(html, "</dd>", nm, be);
                    if (ne >= 0) {
                        String t = htmlToText(html, nm, ne);
                        int L = t.length();
                        if (L >= 2 && t.charAt(0) == '[' && t.charAt(L - 1) == ']') t = t.substring(1, L - 1);
                        po.name = t;
                    }
                }
                r.posts.add(po);
            }
            p = nx;
        }
        return r;
    }

    // ------------------------------------------------------------ thread list page
    static boolean allNumeric(String s) {
        int L = s.length();
        if (L == 0 || L > 9) return false;
        for (int i = 0; i < L; i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || c == ',')) return false;
        }
        return true;
    }

    static List<String> collectNodes(String s, int from, int e, int maxn) {
        List<String> out = new ArrayList<String>();
        int p = from;
        while (p < e && out.size() < maxn) {
            if (s.charAt(p) == '<') {
                int q = tagEnd(s, p + 1, e);
                if (q < 0) break;
                p = q + 1;
                continue;
            }
            int r = p;
            while (r < e && s.charAt(r) != '<') r++;
            String t = htmlToText(s, p, r);
            if (t.length() > 0) out.add(t);
            p = r;
        }
        return out;
    }

    /** appends the threads of board `bid` found in the page to out (no duplicates); returns how many were new */
    static int parseThreads(String html, String bid, List<Thr> out) {
        int end = html.length();
        String want = "bid=" + bid + "/";
        int cnt = 0;
        int p = 0;
        while ((p = f(html, "href=\"", p, end)) >= 0) {
            p += 6;
            int q = ch(html, '"', p, end);
            if (q < 0) break;
            int thr = f(html, "/thr_res/", p, q);
            int tid = thr >= 0 ? f(html, "/tid=", thr, q) : -1;
            if (thr < 0 || tid < 0 || f(html, want, p, q) < 0 || f(html, "rcp=", p, q) >= 0 || (q - p) > 400) { p = q; continue; }
            StringBuilder tb = new StringBuilder();
            int d = tid + 5;
            while (d < q && html.charAt(d) >= '0' && html.charAt(d) <= '9' && tb.length() < 23) tb.append(html.charAt(d++));
            if (tb.length() == 0) { p = q; continue; }
            int sl = tid - (thr + 9);
            if (sl >= 64) { p = q; continue; }
            String scope = html.substring(thr + 9, tid);
            int gt = ch(html, '>', q, end);
            if (gt < 0) break;
            int ie = f(html, "</a>", gt, end);
            if (ie < 0) ie = end;
            int next = f(html, "/thr_res/", ie, end);
            int re = ie + 1200 < end ? ie + 1200 : end;
            if (next >= 0 && next < re) re = next;
            List<String> nodes = collectNodes(html, gt + 1, re, 8);
            String title = null;
            int replies = -1;
            if (nodes.size() > 0) title = nodes.get(0);
            for (int i = 1; i < nodes.size(); i++) {
                if (allNumeric(nodes.get(i))) { replies = atoi(nodes.get(i).replace(",", ""), 0); break; }
            }
            if (title == null) {
                int ta = f(html, "title=\"", q, gt);
                if (ta >= 0) {
                    ta += 7;
                    int te = ch(html, '"', ta, gt);
                    if (te >= 0) title = htmlToText(html, ta, te);
                }
            }
            if (title == null || title.length() == 0) title = "(untitled)";
            String tids = tb.toString();
            Thr found = null;
            for (Thr t : out) if (t.tid.equals(tids)) { found = t; break; }
            if (found != null) {
                if (found.title.equals("(untitled)") && !title.equals("(untitled)")) found.title = title;
                if (found.replies < 0 && replies >= 0) found.replies = replies;
            } else {
                Thr t = new Thr();
                t.tid = tids; t.scope = scope; t.title = title; t.replies = replies;
                out.add(t);
                cnt++;
            }
            p = ie < end ? ie : end;
        }
        return cnt;
    }

    // ------------------------------------------------------------ board parent info
    static List<Crumb> getCrumbs(String html) {
        List<Crumb> out = new ArrayList<Crumb>();
        int end = html.length();
        int b = f(html, "id=\"breadcrumbs\"", 0, end);
        if (b < 0) return out;
        int lim = f(html, "<div id=\"social\"", b, end);
        if (lim < 0 || lim - b > 6000) lim = (end - b > 6000) ? b + 6000 : end;
        final String EL = "itemprop=\"itemListElement\"";
        int p = b;
        while (out.size() < 10) {
            int it = f(html, EL, p, lim);
            if (it < 0) break;
            int nx = f(html, EL, it + 10, lim);
            int be = nx >= 0 ? nx : lim;
            Crumb c = new Crumb();
            int h = f(html, "href=\"", it, be);
            if (h >= 0) {
                h += 6;
                int q = ch(html, '"', h, be);
                if (q >= 0) c.href = html.substring(h, Math.min(q, h + 199));
            }
            int nm = f(html, "itemprop=\"name\">", it, be);
            if (nm >= 0) {
                nm += 16;
                int ne = f(html, "</span>", nm, be);
                if (ne >= 0) { String t = htmlToText(html, nm, ne); c.name = t.length() > 95 ? t.substring(0, 95) : t; }
            }
            if (c.name.length() > 0) out.add(c);
            p = be;
            if (nx < 0) break;
        }
        return out;
    }

    /** returns {area, boardName} (either may be empty) */
    static String[] parseBoardInfo(String html, String bid, boolean isBoardPage) {
        String area = "", bname = "";
        List<Crumb> cr = getCrumbs(html);
        int n = cr.size();
        String want = "bid=" + bid + "/";
        for (int i = 0; i < n; i++) {
            Crumb c = cr.get(i);
            if (area.length() == 0 && c.href.contains("/areatop/")) area = c.name;
            if (bname.length() == 0 && c.href.contains("/thr_tl/") && c.href.contains(want)) bname = c.name;
        }
        if (bname.length() == 0 && isBoardPage && n >= 2 && cr.get(n - 1).href.length() == 0) bname = cr.get(n - 1).name;
        if (area.length() == 0 || bname.length() == 0) {
            int end = html.length();
            String lit = "property=\"og:site_name\" content=\"";
            int m = f(html, lit, 0, end);
            if (m >= 0) {
                m += lit.length();
                int q = ch(html, '"', m, end);
                if (q >= 0) {
                    String t = htmlToText(html, m, q);
                    int sep = t.indexOf('｜'); /* ｜ */
                    if (sep >= 0) {
                        String right = t.substring(sep + 1);
                        t = t.substring(0, sep);
                        String brand = "爆サイ.com";
                        if (right.startsWith(brand)) right = right.substring(brand.length());
                        if (area.length() == 0 && right.length() > 0) area = right;
                    }
                    if (bname.length() == 0 && t.length() > 0) {
                        String suf = "掲示板"; /* 掲示板 */
                        if (t.length() > suf.length() && t.endsWith(suf)) t = t.substring(0, t.length() - suf.length());
                        bname = t;
                    }
                }
            }
        }
        return new String[] {area, bname};
    }

    // ------------------------------------------------------------ area pages
    static boolean genericLabel(String s) {
        if (s.length() == 0) return true;
        if (s.contains("もっと見る")) return true; /* もっと見る */
        return s.endsWith("へ"); /* ...へ */
    }

    static List<AreaBoard> parseAreaBoards(String html, String acode) {
        List<AreaBoard> out = new ArrayList<AreaBoard>();
        int end = html.length();
        String want = "acode=" + acode + "/";
        int p = 0;
        while ((p = f(html, "href=\"", p, end)) >= 0) {
            p += 6;
            int q = ch(html, '"', p, end);
            if (q < 0) break;
            int thr = f(html, "/thr_tl/", p, q);
            if (thr < 0 || (q - p) > 400 || f(html, want, thr, q) < 0 || f(html, "/ctgid=", thr, q) < 0) { p = q; continue; }
            int b = f(html, "bid=", thr, q);
            if (b < 0) { p = q; continue; }
            int e = b + 4;
            while (e < q && html.charAt(e) >= '0' && html.charAt(e) <= '9') e++;
            if (e == b + 4) { p = q; continue; }
            int sl = e - (thr + 8);
            if (sl == 0 || sl >= 64) { p = q; continue; }
            String scope = html.substring(thr + 8, e);
            String name = "";
            int gt = ch(html, '>', q, end);
            if (gt >= 0) {
                int ae = f(html, "</a>", gt, end);
                if (ae >= 0 && ae - gt < 800) {
                    String t = clean(htmlToText(html, gt + 1, ae));
                    if (!genericLabel(t)) name = t.length() > 95 ? t.substring(0, 95) : t;
                }
            }
            AreaBoard found = null;
            for (AreaBoard x : out) if (x.scope.equals(scope)) { found = x; break; }
            if (found != null) {
                if (found.name.length() == 0 && name.length() > 0) found.name = name;
            } else {
                AreaBoard ab = new AreaBoard();
                ab.scope = scope; ab.name = name;
                out.add(ab);
            }
            p = q;
        }
        return out;
    }

    // ------------------------------------------------------------ previous / next thread
    static Link linkAfter(String s, int from, int limit, int hend) {
        int h = f(s, "href=\"", from, limit);
        if (h < 0) return new Link();
        h += 6;
        int q = ch(s, '"', h, limit);
        if (q < 0) return new Link();
        int thr = f(s, "/thr_res/", h, q);
        int tid = thr >= 0 ? f(s, "/tid=", thr, q) : -1;
        if (thr < 0 || tid < 0) return new Link();
        int sl = tid - (thr + 9);
        if (sl <= 0 || sl >= 64) return new Link();
        Link l = new Link();
        l.scope = s.substring(thr + 9, tid);
        StringBuilder tb = new StringBuilder();
        for (int d = tid + 5; d < q && s.charAt(d) >= '0' && s.charAt(d) <= '9' && tb.length() < 23; d++) tb.append(s.charAt(d));
        if (tb.length() == 0) return new Link();
        l.tid = tb.toString();
        int gt = ch(s, '>', q, hend);
        int ae = gt >= 0 ? f(s, "</a>", gt, hend) : -1;
        if (ae >= 0 && ae - gt < 1200) {
            String t = clean(htmlToText(s, gt + 1, ae));
            l.title = t.length() > 159 ? t.substring(0, 159) : t;
        }
        return l;
    }

    /** {previous, next}; "前スレ"/"次スレ" labels inside the page's #thr_pager */
    static Link[] parseThreadLinks(String html) {
        Link[] r = {new Link(), new Link()};
        int end = html.length();
        int pager = f(html, "id=\"thr_pager\"", 0, end);
        if (pager < 0) return r;
        int pend = f(html, "</dd>", pager, end);
        if (pend < 0 || pend - pager > 4000) pend = (end - pager > 4000) ? pager + 4000 : end;
        int m = f(html, "前スレ", pager, pend); /* 前スレ */
        int n = f(html, "次スレ", pager, pend); /* 次スレ */
        if (m >= 0) r[0] = linkAfter(html, m, (n >= 0 && n > m) ? n : pend, pend);
        if (n >= 0) r[1] = linkAfter(html, n, (m >= 0 && m > n) ? m : pend, pend);
        return r;
    }

    static List<AreaLink> parseAreaLinks(String html) {
        List<AreaLink> out = new ArrayList<AreaLink>();
        int end = html.length();
        int p = 0;
        while ((p = f(html, "href=\"", p, end)) >= 0) {
            p += 6;
            int q = ch(html, '"', p, end);
            if (q < 0) break;
            int a = f(html, "/areatop/acode=", p, q);
            if (a < 0) a = f(html, "/areamain/acode=", p, q);
            if (a < 0) a = f(html, "/areamenu/acode=", p, q);
            if (a < 0 || (q - p) > 300) { p = q; continue; }
            int d = f(html, "acode=", a, q) + 6;
            int ac = 0, digits = 0;
            while (d < q && html.charAt(d) >= '0' && html.charAt(d) <= '9' && digits < 4) { ac = ac * 10 + (html.charAt(d) - '0'); d++; digits++; }
            if (ac < 1 || ac > 999) { p = q; continue; }
            String name = "";
            int gt = ch(html, '>', q, end);
            int ae = gt >= 0 ? f(html, "</a>", gt, end) : -1;
            if (ae >= 0 && ae - gt < 800) {
                String t = clean(htmlToText(html, gt + 1, ae));
                for (int i = 0; i < t.length(); i++) {
                    char c = t.charAt(i);
                    if (c == ' ' || (c >= '0' && c <= '9') || c == ',') { t = t.substring(0, i); break; }
                }
                if (t.length() > 1 && t.endsWith("へ")) t = t.substring(0, t.length() - 1);
                name = t.length() > 63 ? t.substring(0, 63) : t;
            }
            AreaLink found = null;
            for (AreaLink x : out) if (x.acode == ac) { found = x; break; }
            if (found != null) {
                if (found.name.length() == 0 || (name.length() > found.name.length() && name.startsWith(found.name))) found.name = name;
            } else {
                AreaLink al = new AreaLink();
                al.acode = ac; al.name = name;
                out.add(al);
            }
            p = q;
        }
        return out;
    }

    /** "爆サイ.com -東京版メニュー -" -> "東京版"; "" when not an area page */
    static String parseAreaTitle(String html) {
        int end = html.length();
        int ts = f(html, "<title>", 0, end);
        int te = ts >= 0 ? f(html, "</title>", ts, end) : -1;
        if (ts < 0 || te < 0 || te - ts > 400) return "";
        ts += 7;
        int brand = f(html, "爆サイ", ts, te);
        if (brand < 0) return "";
        int han = f(html, "版", brand + 3, te);
        if (han < 0) return "";
        int s = han;
        while (s > brand + 3 && html.charAt(s - 1) >= 0x80) s--;
        int L = han + 1 - s;
        if (L < 3 || L >= 64) return "";
        return html.substring(s, han + 1);
    }

    // ------------------------------------------------------------ serialisation
    static void esc(StringBuilder b, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\t': b.append("\\t"); break;
                case '\r': break;
                default: b.append(c);
            }
        }
    }

    static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder w = new StringBuilder(s.length());
        for (int r = 0; r < s.length(); r++) {
            char c = s.charAt(r);
            if (c == '\\' && r + 1 < s.length()) {
                r++;
                char d = s.charAt(r);
                w.append(d == 'n' ? '\n' : d == 't' ? '\t' : d);
            } else w.append(c);
        }
        return w.toString();
    }

    static String plSerialize(List<Post> l, String title, int total) {
        StringBuilder b = new StringBuilder(1 << 16);
        b.append("#v1\n#title\t");
        esc(b, title);
        b.append("\n#total\t").append(total).append('\n');
        for (Post p : l) {
            b.append(p.num).append('\t');
            esc(b, p.time);
            b.append('\t');
            esc(b, p.name);
            b.append('\t');
            esc(b, p.body);
            b.append('\n');
        }
        return b.toString();
    }

    static LogData plDeserialize(String data) {
        LogData r = new LogData();
        int pos = 0, n = data.length();
        while (pos < n) {
            int nl = data.indexOf('\n', pos);
            if (nl < 0) nl = n;
            String line = data.substring(pos, nl);
            pos = nl + 1;
            if (line.length() == 0) continue;
            if (line.charAt(0) == '#') {
                if (line.startsWith("#title\t")) r.title = unesc(line.substring(7));
                else if (line.startsWith("#total\t")) r.total = atoi(line, 7);
            } else {
                int t1 = line.indexOf('\t');
                int t2 = t1 >= 0 ? line.indexOf('\t', t1 + 1) : -1;
                int t3 = t2 >= 0 ? line.indexOf('\t', t2 + 1) : -1;
                if (t3 >= 0) {
                    int num = atoi(line, 0);
                    if (num > 0) {
                        Post p = new Post();
                        p.num = num;
                        p.time = unesc(line.substring(t1 + 1, t2));
                        p.name = unesc(line.substring(t2 + 1, t3));
                        p.body = unesc(line.substring(t3 + 1));
                        r.posts.add(p);
                    }
                }
            }
        }
        return r;
    }

    static String tlSerialize(List<Thr> l) {
        StringBuilder b = new StringBuilder("#v1\n");
        for (Thr t : l) {
            b.append(t.tid).append('\t').append(t.replies).append('\t').append(t.scope).append('\t');
            esc(b, t.title);
            b.append('\n');
        }
        return b.toString();
    }

    static List<Thr> tlDeserialize(String data) {
        List<Thr> out = new ArrayList<Thr>();
        int pos = 0, n = data.length();
        while (pos < n) {
            int nl = data.indexOf('\n', pos);
            if (nl < 0) nl = n;
            String line = data.substring(pos, nl);
            pos = nl + 1;
            if (line.length() == 0 || line.charAt(0) == '#') continue;
            int t1 = line.indexOf('\t');
            int t2 = t1 >= 0 ? line.indexOf('\t', t1 + 1) : -1;
            int t3 = t2 >= 0 ? line.indexOf('\t', t2 + 1) : -1;
            if (t3 < 0) continue;
            Thr t = new Thr();
            t.tid = line.substring(0, t1);
            try { t.replies = Integer.parseInt(line.substring(t1 + 1, t2)); } catch (NumberFormatException e) { t.replies = -1; }
            t.scope = line.substring(t2 + 1, t3);
            t.title = unesc(line.substring(t3 + 1));
            out.add(t);
        }
        return out;
    }

    /** adds the posts of src that are not in dst (dst is kept sorted by number); returns how many */
    static int plMerge(List<Post> dst, List<Post> src) {
        java.util.Collections.sort(dst, POST_CMP);
        java.util.HashSet<Integer> have = new java.util.HashSet<Integer>();
        for (Post p : dst) have.add(p.num);
        int added = 0;
        for (Post p : src) if (have.add(p.num)) { dst.add(p); added++; }
        if (added > 0) java.util.Collections.sort(dst, POST_CMP);
        return added;
    }

    static final java.util.Comparator<Post> POST_CMP = new java.util.Comparator<Post>() {
        public int compare(Post a, Post b) { return a.num < b.num ? -1 : (a.num == b.num ? 0 : 1); }
    };
}
