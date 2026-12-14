package jp.bakusai.viewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bakusai viewer. One activity, two pages: thread list and thread. Same functions as the Windows version. */
public class MainActivity extends Activity {
    private Store store;
    private final Handler h = new Handler(Looper.getMainLooper());

    // views
    private Spinner spBoard;
    private EditText etUrl, etFilter, etSearch;
    private Button bSort;
    private TextView tvStatus, tvHead, tvTurl, tvHits;
    private ListView lvThreads, lvPosts;
    private View pageList, pageThread;
    private ListAdapterRows rows;
    private PostAdapter postAdapter;

    // job state
    private boolean busy;
    private Worker.Job pending;

    // thread list state
    private List<Parser.Thr> tl = new ArrayList<Parser.Thr>();
    private int[] map = new int[0];
    private boolean chainMode, sortSaved;
    private String chainTid = "";
    private String curCache = "";
    private int curBoard = -1;
    private List<Integer> spIds = new ArrayList<Integer>();

    // selected thread / displayed log
    private String selTid = "", selScope = "", selTitle = "", shownTid = "";
    private Store.Log log = new Store.Log();
    private final ArrayList<Integer> jumpStack = new ArrayList<Integer>();

    // in-thread search
    private String findQ = "";
    private final List<int[]> hits = new ArrayList<int[]>();
    private int hitCur = -1;

    // tree dialog
    private Dialog treeDlg;
    private ListView treeList;
    private EditText treeFilter;
    private final HashSet<Integer> expanded = new HashSet<Integer>();
    private final List<int[]> nodes = new ArrayList<int[]>(); /* {type 0 root/1 area/2 board, index} */
    private BaseAdapter treeAdapter;

    private final Runnable fetchSel = new Runnable() { public void run() { startThreadFetch(0); } };

    // ------------------------------------------------------------ folding for searches
    static String fold(String s) {
        char[] a = s.toCharArray();
        for (int i = 0; i < a.length; i++) {
            char c = Character.toLowerCase(a[i]);
            if (c >= 0xFF21 && c <= 0xFF3A) c = (char) (c - 0xFEE0 + 0x20);
            else if (c >= 0xFF41 && c <= 0xFF5A) c = (char) (c - 0xFEE0);
            else if (c >= 0xFF10 && c <= 0xFF19) c = (char) (c - 0xFEE0);
            else if ((c >= 0x30A1 && c <= 0x30F6) || c == 0x30FD || c == 0x30FE) c = (char) (c - 0x60);
            a[i] = c;
        }
        return new String(a);
    }

    // ------------------------------------------------------------ UI helpers
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(dp(36));
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setOnClickListener(l);
        return b;
    }

    private HorizontalScrollView barOf(View... vs) {
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : vs) ll.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.addView(ll);
        return sv;
    }

    private void setStatus(String s) { tvStatus.setText(s); }

    private void hideKb() {
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        View v = getCurrentFocus();
        if (im != null && v != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // ------------------------------------------------------------ create
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Net.sdk = Build.VERSION.SDK_INT;
        store = new Store(getFilesDir());
        Worker.store = store;
        Worker.ls = new Worker.Listener() {
            public void status(final String s) { h.post(new Runnable() { public void run() { if (busy) setStatus(s); } }); }
            public void part(final String tid) {
                h.post(new Runnable() { public void run() { if (tid.equals(selTid)) renderThread(true); } });
            }
        };
        store.boardsLoad();
        sortSaved = store.sortSaved();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        // row 1: board dropdown + tree
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        spBoard = new Spinner(this);
        r1.addView(spBoard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r1.addView(btn("ツリー", new View.OnClickListener() { public void onClick(View v) { showTree(); } }));
        root.addView(r1);
        spBoard.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (pos < 0 || pos >= spIds.size()) return;
                int bi = spIds.get(pos);
                if (bi < 0 || bi == curBoard) return;
                loadBoard(bi);
            }
            public void onNothingSelected(AdapterView<?> p) { }
        });

        // row 2: url + list
        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        etUrl = new EditText(this);
        etUrl.setSingleLine(true);
        etUrl.setHint("https://bakusai.com/thr_tl/…/bid=…/ またはスレッドのURL");
        etUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        etUrl.setImeOptions(EditorInfo.IME_ACTION_GO);
        etUrl.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKb(); doListClick(); return true; }
        });
        r2.addView(etUrl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r2.addView(btn("一覧", new View.OnClickListener() { public void onClick(View v) { hideKb(); doListClick(); } }));
        root.addView(r2);

        FrameLayout pages = new FrameLayout(this);
        pageList = buildListPage();
        pageThread = buildThreadPage();
        pages.addView(pageList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pages.addView(pageThread, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageThread.setVisibility(View.GONE);
        root.addView(pages, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tvStatus = new TextView(this);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvStatus.setBackgroundColor(0xFFEEEEEE);
        tvStatus.setPadding(dp(6), dp(3), dp(6), dp(3));
        tvStatus.setMaxLines(3);
        root.addView(tvStatus, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);

        refillSpinner();
        String last = store.read("last_url.txt");
        if (last != null) {
            last = last.trim();
            etUrl.setText(last);
            String path = pathOf(last);
            if (path != null && path.contains("bid=") && !path.contains("/thr_res/")) {
                curCache = Store.hashName(path);
                String c = Store.canonBoard(path);
                if (c != null) { curBoard = store.boardFind(c); syncSpinner(); }
                loadCache();
                if (!tl.isEmpty()) setStatus("前回の一覧(" + tl.size() + "件)を表示中。[一覧]で最新を取得");
            }
        }
        if (tl.isEmpty()) setStatus("掲示板をツリー・プルダウンから選ぶか、URLを入力して [一覧] を押してください");
    }

    @Override
    protected void onDestroy() {
        Worker.gen++;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (pageThread.getVisibility() == View.VISIBLE) {
            if (!jumpStack.isEmpty()) {
                int pos = jumpStack.remove(jumpStack.size() - 1);
                lvPosts.setSelectionFromTop(pos, 0);
                return;
            }
            showPage(false);
            return;
        }
        if (chainMode) { backToList(); return; }
        super.onBackPressed();
    }

    private void showPage(boolean thread) {
        pageThread.setVisibility(thread ? View.VISIBLE : View.GONE);
        pageList.setVisibility(thread ? View.GONE : View.VISIBLE);
        hideKb();
    }

    // ------------------------------------------------------------ list page
    private View buildListPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        LinearLayout fr = new LinearLayout(this);
        fr.setOrientation(LinearLayout.HORIZONTAL);
        fr.setGravity(Gravity.CENTER_VERTICAL);
        etFilter = new EditText(this);
        etFilter.setSingleLine(true);
        etFilter.setHint("一覧を検索");
        etFilter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        etFilter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) { fillList(); }
        });
        fr.addView(etFilter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bSort = btn("", new View.OnClickListener() {
            public void onClick(View v) { sortSaved = !sortSaved; store.setSortSaved(sortSaved); sortLabel(); fillList(); }
        });
        sortLabel();
        fr.addView(bSort);
        p.addView(fr);
        p.addView(barOf(
                btn("◀前頁", new View.OnClickListener() { public void onClick(View v) { shiftPage(-1); } }),
                btn("次頁▶", new View.OnClickListener() { public void onClick(View v) { shiftPage(1); } }),
                btn("続き200件", new View.OnClickListener() { public void onClick(View v) { startListMore(); } }),
                btn("履歴", new View.OnClickListener() { public void onClick(View v) { histShow(); } }),
                btn("◀一覧へ", new View.OnClickListener() { public void onClick(View v) { backToList(); } }),
                btn("ログ削除", new View.OnClickListener() { public void onClick(View v) { deleteLogs(); } }),
                btn("現在のスレッド", new View.OnClickListener() {
                    public void onClick(View v) { if (selTid.length() > 0) showPage(true); else setStatus("まだスレッドを開いていません"); }
                })));
        lvThreads = new ListView(this);
        rows = new ListAdapterRows();
        lvThreads.setAdapter(rows);
        lvThreads.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int pos, long id) {
                if (pos < 0 || pos >= map.length) return;
                Parser.Thr t = tl.get(map[pos]);
                selectThread(t.tid, t.scope, t.title);
            }
        });
        p.addView(lvThreads, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return p;
    }

    private void sortLabel() { bSort.setText(sortSaved ? "保存済を上:ON" : "保存済を上:OFF"); }

    private final class ListAdapterRows extends BaseAdapter {
        List<String> data = new ArrayList<String>();
        public int getCount() { return data.size(); }
        public Object getItem(int i) { return data.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View cv, ViewGroup parent) {
            TextView t = (TextView) cv;
            if (t == null) {
                t = new TextView(MainActivity.this);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                t.setPadding(dp(8), dp(8), dp(8), dp(8));
                t.setMaxLines(3);
            }
            t.setText(data.get(i));
            return t;
        }
    }

    private void fillList() {
        String flt = fold(etFilter.getText().toString());
        int n = tl.size();
        boolean[] saved = new boolean[n];
        for (int i = 0; i < n; i++) saved[i] = store.logExists(tl.get(i).tid);
        int[] m = new int[n];
        int k = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < n; i++) {
                if (sortSaved && (saved[i] ? 0 : 1) != pass) continue;
                if (!sortSaved && pass > 0) continue;
                if (flt.length() > 0 && !fold(tl.get(i).title).contains(flt)) continue;
                m[k++] = i;
            }
        }
        map = new int[k];
        System.arraycopy(m, 0, map, 0, k);
        List<String> d = new ArrayList<String>(k);
        for (int j = 0; j < k; j++) {
            Parser.Thr t = tl.get(map[j]);
            d.add((saved[map[j]] ? "● " : "") + (t.replies >= 0 ? "[" + t.replies + "] " : "") + t.title);
        }
        rows.data = d;
        rows.notifyDataSetChanged();
    }

    private void loadCache() {
        String d = curCache.length() > 0 ? store.read(curCache) : null;
        tl = d != null ? Parser.tlDeserialize(d) : new ArrayList<Parser.Thr>();
        fillList();
    }

    // ------------------------------------------------------------ boards
    private void refillSpinner() {
        List<String> labels = new ArrayList<String>();
        spIds = new ArrayList<Integer>();
        labels.add("(掲示板を選択)");
        spIds.add(-1);
        for (int i : store.boardOrder()) {
            Store.Board b = store.boards.get(i);
            labels.add((b.area.length() > 0 ? b.area + " / " : "") + b.name);
            spIds.add(i);
        }
        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spBoard.setAdapter(ad);
        syncSpinner();
    }

    private void syncSpinner() {
        int pos = 0;
        for (int i = 0; i < spIds.size(); i++) if (spIds.get(i) == curBoard) pos = i;
        spBoard.setSelection(pos, false);
    }

    private void loadBoard(int bi) {
        if (bi < 0 || bi >= store.boards.size()) return;
        etUrl.setText("https://bakusai.com" + store.boards.get(bi).path);
        doListClick();
    }

    /** "https://bakusai.com/x/y/" -> "/x/y/" (only bakusai.com is accepted); null when invalid */
    private static String pathOf(String url) {
        String u = url.trim();
        String p = u;
        if (u.startsWith("http://")) p = u.substring(7);
        else if (u.startsWith("https://")) p = u.substring(8);
        else if (!u.startsWith("/")) return null;
        if (!u.startsWith("/")) {
            int sl = p.indexOf('/');
            String host = sl >= 0 ? p.substring(0, sl) : p;
            if (!host.equalsIgnoreCase("bakusai.com") && !host.equalsIgnoreCase("www.bakusai.com")) return null;
            p = sl >= 0 ? p.substring(sl) : "/";
        }
        int hash = p.indexOf('#');
        if (hash >= 0) p = p.substring(0, hash);
        if (p.indexOf('?') < 0 && !p.endsWith("/")) p += "/";
        return p;
    }

    private void doListClick() {
        String u = etUrl.getText().toString().trim();
        String path = pathOf(u);
        if (path == null) { setStatus("URLは https://bakusai.com/... の形式で入力してください"); return; }
        store.write("last_url.txt", u);
        if (path.contains("/thr_res/")) {
            String[] ts = parseThreadUrl(path);
            if (ts == null) { setStatus("スレッドURLを解釈できません"); return; }
            selectThread(ts[0], ts[1], null);
            return;
        }
        if (Worker.getBid(path) == null) { setStatus("掲示板のURL(…/bid=数字/ を含むもの)か、スレッドのURLを入力してください"); return; }
        curCache = Store.hashName(path);
        chainMode = false;
        String c = Store.canonBoard(path);
        curBoard = c != null ? store.boardFind(c) : -1;
        syncSpinner();
        loadCache();
        showPage(false);
        Worker.Job j = new Worker.Job();
        j.kind = Worker.LIST;
        j.url = path;
        j.cache = curCache;
        startJob(j);
        setStatus(tl.isEmpty() ? "一覧を取得中…" : "前回の一覧(" + tl.size() + "件)を表示。最新を取得中…");
    }

    private static String[] parseThreadUrl(String path) {
        int thr = path.indexOf("/thr_res/");
        if (thr < 0) return null;
        int t = path.indexOf("/tid=", thr);
        if (t < 0) return null;
        String scope = path.substring(thr + 9, t);
        if (scope.length() == 0 || scope.length() >= 64) return null;
        int d = t + 5, e = d;
        while (e < path.length() && Character.isDigit(path.charAt(e))) e++;
        if (e == d) return null;
        return new String[] {path.substring(d, e), scope};
    }

    private void startListMore() {
        if (chainMode) { setStatus("先に[一覧]を押して、掲示板のスレッド一覧を表示してください"); return; }
        String path = pathOf(etUrl.getText().toString());
        if (path == null || path.contains("/thr_res/") || Worker.getBid(path) == null) { setStatus("掲示板の一覧を表示してから押してください"); return; }
        if (Worker.splitPage(path, new String[1]) > 0) { setStatus("ページ番号(p=)付きのURLでは使えません。[一覧]で通常の一覧に戻してください"); return; }
        if (!Store.hashName(path).equals(curCache)) { setStatus("先に[一覧]を押してください"); return; }
        Worker.Job j = new Worker.Job();
        j.kind = Worker.LIST;
        j.mode = 1;
        j.url = path;
        j.cache = curCache;
        startJob(j);
        setStatus("続きのスレッド一覧を取得中…");
    }

    /** list page N of the board (p=N): the site shows 30 threads per page */
    private void shiftPage(int delta) {
        String path = pathOf(etUrl.getText().toString());
        if (path == null || path.contains("/thr_res/") || Worker.getBid(path) == null) { setStatus("掲示板の一覧を表示してから押してください"); return; }
        String[] bb = new String[1];
        int page = Worker.splitPage(path, bb);
        if (page < 1) page = 1;
        page += delta;
        if (page < 1) page = 1;
        etUrl.setText("https://bakusai.com" + bb[0] + (page > 1 ? "p=" + page + "/" : ""));
        hideKb();
        doListClick();
    }

    private void backToList() {
        if (!chainMode) { setStatus("すでにスレッド一覧です"); return; }
        chainMode = false;
        loadCache();
        showPage(false);
        setStatus(tl.isEmpty() ? "保存された一覧がありません。[一覧] を押してください" : "スレッド一覧に戻りました(" + tl.size() + "件)。最新にするには [一覧]");
    }

    // ------------------------------------------------------------ history / chain lists
    private void applyThreadBlob(String blob) {
        List<Parser.Thr> nl = new ArrayList<Parser.Thr>();
        for (String line : blob.split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length < 3) continue;
            Parser.Thr t = new Parser.Thr();
            t.tid = f[0]; t.scope = f[1]; t.title = f[2].length() > 0 ? f[2] : "(tid=" + f[0] + ")";
            nl.add(t);
        }
        if (nl.isEmpty()) return;
        tl = nl;
        fillList();
    }

    private void histShow() {
        String d = store.histRead();
        if (d == null || d.length() == 0) { setStatus("閲覧履歴はまだありません(スレッドを開くと残ります)"); return; }
        chainMode = true;
        chainTid = "";
        applyThreadBlob(d);
        showPage(false);
        setStatus("閲覧履歴 " + tl.size() + "件(新しい順、●はログ保存済み)。選ぶとそのスレッドを表示します");
    }

    private void startChain() {
        if (selTid.length() == 0) { setStatus("先にスレッドを選んでください"); return; }
        chainMode = true;
        chainTid = selTid;
        String cached = store.read(Store.chainName(selTid));
        if (cached != null) applyThreadBlob(cached);
        showPage(false);
        Worker.Job j = new Worker.Job();
        j.kind = Worker.CHAIN;
        j.tid = selTid;
        j.scope = selScope;
        j.url = selTitle;
        startJob(j);
        setStatus("過去ログ(前スレ・次スレ)をたどっています…");
    }

    // ------------------------------------------------------------ jobs
    private void startJob(Worker.Job j) {
        Worker.gen++;
        if (busy) { pending = j; return; }
        launch(j);
    }

    private void launch(final Worker.Job j) {
        j.gen = Worker.gen;
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                final Worker.Result r = Worker.run(j);
                h.post(new Runnable() { public void run() { onDone(r); } });
            }
        }).start();
    }

    private void startThreadFetch(int mode) {
        if (selTid.length() == 0) return;
        Worker.Job j = new Worker.Job();
        j.kind = Worker.THREAD;
        j.mode = mode;
        j.tid = selTid;
        j.scope = selScope;
        startJob(j);
        setStatus(mode == 1 ? "全ページを再取得中…(時間がかかります)" : "全レスを確認・取得中…");
    }

    private void startAreaFetch(int acode) {
        Worker.Job j = new Worker.Job();
        j.kind = Worker.AREA;
        j.scope = "acode=" + acode;
        for (Store.Board b : store.boards) {
            if (Store.pathNum(b.path, "acode=") == acode && b.area.length() > 0) { j.area = b.area; break; }
        }
        startJob(j);
        setStatus((j.area.length() > 0 ? j.area : "地域") + " の掲示板一覧を取得中…");
    }

    private void startTopFetch() {
        Worker.Job j = new Worker.Job();
        j.kind = Worker.TOP;
        for (Store.Area a : store.areas) {
            String n = a.name;
            if (a.acode > 0 && a.acode < 64 && n.length() >= 2 && n.endsWith("版")) j.known[a.acode] = true;
        }
        startJob(j);
        setStatus("地域の一覧を取得中…(トップページと各地域を調べるため、1分ほどかかります)");
    }

    private void onDone(Worker.Result r) {
        busy = false;
        String msg = null;
        if (r.err == 1) msg = "通信に失敗しました(ネットワークに接続できません)";
        else if (r.err == 2) msg = "サーバーがエラーを返しました (HTTP " + r.status + ")";
        else if (r.err == 3) msg = "内容を読み取れませんでした(自動で再試行しましたが、正しいページが返りませんでした。少し待ってからもう一度)";

        if (r.bpath.length() > 0) {
            int[] br = store.boardRegister(r.bpath, r.area, r.bname, false);
            boolean isCur = r.kind == Worker.LIST && r.cache.equals(curCache);
            if (isCur) curBoard = br[0];
            if (br[1] == 1) { store.boardsSave(); refillSpinner(); refreshTree(); }
            else if (isCur) syncSpinner();
        }

        if (r.kind == Worker.LIST) {
            if (r.cache.equals(curCache) && !chainMode) {
                if (r.err == 0) {
                    int top = lvThreads.getFirstVisiblePosition();
                    loadCache();
                    if (r.mode == 1 && top > 0 && top < map.length) lvThreads.setSelection(top);
                    int n = tl.size();
                    if (r.soft > 0) setStatus("一覧 " + n + "件。" + r.soft + "ページ目から先は取得できませんでした(HTTP " + r.status + ")。[続き200件]で再試行できます");
                    else if (r.mode == 1) setStatus("続きを取得しました(計 " + n + "件)" + (r.missing != 0 ? "。これで最後です" : "。さらに[続き200件]で取得できます"));
                    else setStatus("一覧を更新しました(" + n + "件)" + (r.missing != 0 ? "" : "。200件以降は[続き200件]で取得できます"));
                } else setStatus(msg);
            }
        } else if (r.kind == Worker.AREA) {
            String an = r.area;
            if (r.err != 0 || r.blob == null) setStatus(an + " の掲示板一覧を取得できませんでした: " + (msg != null ? msg : "中断されました"));
            else {
                int before = store.boards.size(), total = 0;
                boolean ch = false;
                for (String line : r.blob.split("\n")) {
                    int tab = line.indexOf('\t');
                    if (tab < 0) continue;
                    String key = line.substring(0, tab), nm = line.substring(tab + 1);
                    if (key.startsWith("@")) { if (store.areaRegister(Parser.atoi(key, 1), nm, true)) ch = true; }
                    else {
                        String c = Store.canonBoard(key);
                        if (c != null) { int[] br = store.boardRegister(c, an, nm, true); if (br[1] == 1) ch = true; total++; }
                    }
                }
                if (ch) { store.boardsSave(); refillSpinner(); refreshTree(); }
                setStatus(an + " の掲示板 " + total + "件を取得しました(新規 " + (store.boards.size() - before) + "件)");
            }
        } else if (r.kind == Worker.TOP) {
            if (r.err != 0 || r.blob == null) setStatus("地域の一覧を取得できませんでした: " + (msg != null ? msg : "中断されました"));
            else {
                int n = 0;
                boolean ch = false;
                for (String line : r.blob.split("\n")) {
                    int tab = line.indexOf('\t');
                    if (tab < 0 || !line.startsWith("@")) continue;
                    if (store.areaRegister(Parser.atoi(line, 1), line.substring(tab + 1), true)) ch = true;
                    n++;
                }
                if (ch) { store.boardsSave(); refillSpinner(); refreshTree(); }
                setStatus("地域 " + n + "件を取得しました。地域を開くと、その掲示板一覧を取得します");
            }
        } else if (r.kind == Worker.CHAIN) {
            if (r.err != 0) setStatus("過去ログを取得できませんでした: " + msg + " [" + r.diag + "]");
            else if (r.blob != null && chainMode && chainTid.equals(r.tid)) {
                applyThreadBlob(r.blob);
                if (r.missing != 0) {
                    String why = r.missing == 1 ? "通信エラー" : (r.missing == 3 ? "ページを読み取れません" : "HTTPエラー");
                    setStatus("過去ログ " + r.added + "件。続きは取得できませんでした (" + why + " " + r.status + ")。もう一度[過去ログ]を押すと続きから再開します [" + r.diag + "]");
                } else if (r.added <= 1) setStatus("このスレッドに前スレ・次スレのリンクはありません");
                else setStatus("過去ログ " + r.added + "件(新しい順、●はログ保存済み)。選ぶとそのスレッドを全レス表示します");
            }
        } else {
            if (r.tid.equals(selTid)) {
                if (r.added > 0 || !selTid.equals(shownTid)) renderThread(false);
                if (msg != null) setStatus(msg);
                else if (r.missing > 0 && r.soft > 0)
                    setStatus(r.added + "件を追加取得。全" + r.total + "件中、" + r.missing + "件がまだ取得できていません(通信エラー)。[新着]で続きから再試行します");
                else if (r.missing > 0)
                    setStatus(r.added + "件を追加取得。全" + r.total + "件中、欠番が" + r.missing + "件あります(削除・期限切れの可能性)");
                else if (r.added > 0) setStatus(r.added + "件を追加取得しました。全" + r.total + "件を表示中");
                else setStatus("全" + r.total + "件を表示中(新着なし)");
            }
        }
        if (pending != null) {
            Worker.Job j = pending;
            pending = null;
            launch(j);
        }
    }

    // ------------------------------------------------------------ thread page
    private View buildThreadPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        tvHead = new TextView(this);
        tvHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvHead.setTypeface(Typeface.DEFAULT_BOLD);
        tvHead.setPadding(dp(6), dp(3), dp(6), 0);
        p.addView(tvHead);
        tvTurl = new TextView(this);
        tvTurl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvTurl.setTextColor(0xFF555555);
        tvTurl.setPadding(dp(6), 0, dp(6), dp(2));
        tvTurl.setTextIsSelectable(true);
        p.addView(tvTurl);
        p.addView(barOf(
                btn("◀一覧", new View.OnClickListener() { public void onClick(View v) { showPage(false); } }),
                btn("◀前スレ", new View.OnClickListener() { public void onClick(View v) { openLinked(false); } }),
                btn("次スレ▶", new View.OnClickListener() { public void onClick(View v) { openLinked(true); } }),
                btn("過去ログ", new View.OnClickListener() { public void onClick(View v) { startChain(); } }),
                btn("新着", new View.OnClickListener() { public void onClick(View v) { startThreadFetch(0); } }),
                btn("再取得", new View.OnClickListener() {
                    public void onClick(View v) {
                        if (selTid.length() == 0) return;
                        new AlertDialog.Builder(MainActivity.this).setMessage("このスレッドの全ページを取り直します。ページ数が多いと時間がかかります。続けますか?")
                                .setPositiveButton("はい", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) { startThreadFetch(1); }
                                }).setNegativeButton("いいえ", null).show();
                    }
                }),
                btn("ログ削除", new View.OnClickListener() { public void onClick(View v) { deleteLogs(); } })));
        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        etSearch = new EditText(this);
        etSearch.setSingleLine(true);
        etSearch.setHint("スレッド内検索");
        etSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        etSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        etSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) { recomputeHits(false); }
        });
        etSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKb(); findStep(1); return true; }
        });
        sr.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sr.addView(btn("▼", new View.OnClickListener() { public void onClick(View v) { findStep(1); } }));
        sr.addView(btn("▲", new View.OnClickListener() { public void onClick(View v) { findStep(-1); } }));
        tvHits = new TextView(this);
        tvHits.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvHits.setPadding(dp(4), 0, dp(4), 0);
        sr.addView(tvHits);
        p.addView(sr);
        lvPosts = new ListView(this);
        postAdapter = new PostAdapter();
        lvPosts.setAdapter(postAdapter);
        lvPosts.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> a, View v, int pos, long id) {
                if (pos < 0 || pos >= log.posts.size()) return true;
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("post", rowText(log.posts.get(pos))));
                Toast.makeText(MainActivity.this, "#" + log.posts.get(pos).num + " をコピーしました", Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        p.addView(lvPosts, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return p;
    }

    static String rowText(Parser.Post p) { return "#" + p.num + "  " + p.time + "  " + p.name + "\n" + p.body; }

    private static final Pattern ANCH = Pattern.compile("[>＞]{1,2}[0-9,\\-、・]+");
    private static final Pattern NUM = Pattern.compile("[0-9]+");

    private final class PostAdapter extends BaseAdapter {
        public int getCount() { return log.posts.size(); }
        public Object getItem(int i) { return log.posts.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View cv, ViewGroup parent) {
            TextView t = (TextView) cv;
            if (t == null) {
                t = new TextView(MainActivity.this);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                t.setPadding(dp(8), dp(6), dp(8), dp(8));
                t.setMovementMethod(LinkMovementMethod.getInstance());
                t.setLinkTextColor(0xFF0B57D0);
            }
            Parser.Post p = log.posts.get(i);
            String text = rowText(p);
            SpannableStringBuilder sb = new SpannableStringBuilder(text);
            int nl = text.indexOf('\n');
            sb.setSpan(new StyleSpan(Typeface.BOLD), 0, nl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(0xFF2E7D32), 0, nl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            Matcher m = ANCH.matcher(text);
            while (m.find()) {
                if (m.start() < nl) continue;
                Matcher n = NUM.matcher(text.substring(m.start(), m.end()));
                while (n.find()) {
                    final int num;
                    try { num = Integer.parseInt(n.group()); } catch (NumberFormatException e) { continue; }
                    int s = m.start() + n.start(), e = m.start() + n.end();
                    sb.setSpan(new ClickableSpan() {
                        public void onClick(View v) { jumpTo(num); }
                        public void updateDrawState(TextPaint ds) { ds.setColor(0xFF0B57D0); ds.setUnderlineText(true); }
                    }, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            if (findQ.length() > 0) {
                String f = fold(text);
                int k = 0, from = 0, occ = 0;
                int curOcc = (hitCur >= 0 && hitCur < hits.size() && hits.get(hitCur)[0] == i) ? hits.get(hitCur)[1] : -1;
                while ((k = f.indexOf(findQ, from)) >= 0) {
                    sb.setSpan(new BackgroundColorSpan(occ == curOcc ? 0xFFFFA726 : 0xFFFFF59D), k, k + findQ.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    from = k + findQ.length();
                    occ++;
                }
            }
            t.setText(sb);
            return t;
        }
    }

    private int postIndex(int num) {
        int lo = 0, hi = log.posts.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int v = log.posts.get(mid).num;
            if (v == num) return mid;
            if (v < num) lo = mid + 1; else hi = mid - 1;
        }
        return -1;
    }

    private void jumpTo(int num) {
        int idx = postIndex(num);
        if (idx < 0) { setStatus(">>" + num + " のレスはログにありません(削除済み・未取得)"); return; }
        jumpStack.add(lvPosts.getFirstVisiblePosition());
        lvPosts.setSelectionFromTop(idx, 0);
        setStatus(">>" + num + " へ移動しました(戻るキーで元の位置へ)");
    }

    /** opens a thread: shows its saved log at once, then fetches new posts */
    private void selectThread(String tid, String scope, String title) {
        selTid = tid;
        selScope = scope;
        Store.Log lg = store.logLoad(tid);
        selTitle = title != null && title.length() > 0 ? title : (lg.title.length() > 0 ? lg.title : "(tid=" + tid + ")");
        store.histAdd(tid, scope, lg.title.length() > 0 ? lg.title : selTitle);
        jumpStack.clear();
        renderThread(true);
        showPage(true);
        tvTurl.setText("https://bakusai.com/thr_res/" + scope + "/tid=" + tid + "/");
        setStatus("ログを表示しました。新着を確認します…");
        h.removeCallbacks(fetchSel);
        h.postDelayed(fetchSel, 250);
    }

    private void renderThread(boolean forceEnd) {
        boolean sameThread = selTid.equals(shownTid);
        int first = lvPosts.getFirstVisiblePosition();
        boolean atEnd = sameThread && log.posts.size() > 0 && lvPosts.getLastVisiblePosition() >= log.posts.size() - 1;
        log = store.logLoad(selTid);
        shownTid = selTid;
        StringBuilder hd = new StringBuilder(log.title.length() > 0 ? log.title : selTitle);
        String canon = Store.canonBoard(selScope);
        int bi = canon != null ? store.boardFind(canon) : -1;
        if (bi >= 0) {
            Store.Board b = store.boards.get(bi);
            hd.append("\n場所: ").append(b.area.length() > 0 ? b.area + " > " : "").append(b.name);
        }
        hd.append("\n保存 ").append(log.posts.size()).append("件 / 全 ").append(log.total).append("件");
        Parser.Link[] l = store.linkLoad(selTid);
        if (l[0].ok()) hd.append("\n前スレ: ").append(l[0].title.length() > 0 ? l[0].title : l[0].tid);
        if (l[1].ok()) hd.append("\n次スレ: ").append(l[1].title.length() > 0 ? l[1].title : l[1].tid);
        tvHead.setText(hd.toString());
        tvTurl.setText("https://bakusai.com/thr_res/" + selScope + "/tid=" + selTid + "/");
        postAdapter.notifyDataSetChanged();
        if (forceEnd || atEnd || !sameThread) {
            if (log.posts.size() > 0) lvPosts.setSelection(log.posts.size() - 1);
        } else lvPosts.setSelection(first);
        if (findQ.length() > 0) recomputeHits(false);
    }

    private void openLinked(boolean next) {
        if (selTid.length() == 0) { setStatus("先にスレッドを選んでください"); return; }
        Parser.Link[] l = store.linkLoad(selTid);
        Parser.Link x = next ? l[1] : l[0];
        if (!x.ok()) { setStatus(next ? "次スレはありません(または未取得です。少し待ってからもう一度)" : "前スレはありません(または未取得です。少し待ってからもう一度)"); return; }
        selectThread(x.tid, x.scope, x.title);
    }

    // ------------------------------------------------------------ in-thread search
    private void recomputeHits(boolean jump) {
        findQ = fold(etSearch.getText().toString());
        hits.clear();
        hitCur = -1;
        if (findQ.length() > 0) {
            for (int i = 0; i < log.posts.size(); i++) {
                String f = fold(rowText(log.posts.get(i)));
                int k = 0, from = 0, occ = 0;
                while ((k = f.indexOf(findQ, from)) >= 0) {
                    hits.add(new int[] {i, occ});
                    occ++;
                    from = k + findQ.length();
                }
            }
            tvHits.setText(hits.size() + "件");
        } else tvHits.setText("");
        postAdapter.notifyDataSetChanged();
    }

    private void findStep(int dir) {
        if (findQ.length() == 0 || hits.isEmpty()) { tvHits.setText(findQ.length() > 0 ? "0件" : ""); return; }
        int first = lvPosts.getFirstVisiblePosition();
        if (hitCur < 0) {
            hitCur = dir > 0 ? 0 : hits.size() - 1;
            for (int i = 0; i < hits.size(); i++) if (hits.get(i)[0] >= first) { hitCur = dir > 0 ? i : Math.max(0, i - 1); break; }
        } else {
            hitCur += dir;
            if (hitCur >= hits.size()) hitCur = 0;
            if (hitCur < 0) hitCur = hits.size() - 1;
        }
        tvHits.setText((hitCur + 1) + " / " + hits.size() + "件");
        lvPosts.setSelectionFromTop(hits.get(hitCur)[0], 0);
        postAdapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------ delete logs
    private void deleteLogs() {
        new AlertDialog.Builder(this).setTitle("ログ削除").setMessage("保存したログを削除します。")
                .setPositiveButton("このスレッドだけ", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (selTid.length() == 0) { setStatus("先に削除するスレッドを開いてください"); return; }
                        Worker.gen++;
                        boolean ok = store.delete(Store.logName(selTid));
                        store.delete(Store.lnkName(selTid));
                        store.delete(Store.chainName(selTid));
                        log = new Store.Log();
                        shownTid = "";
                        postAdapter.notifyDataSetChanged();
                        tvHead.setText(selTitle + "\n(ログを削除しました)");
                        fillList();
                        setStatus(ok ? "このスレッドのログを削除しました" : "このスレッドのログはありません");
                    }
                })
                .setNegativeButton("すべて削除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        new AlertDialog.Builder(MainActivity.this).setMessage("保存済みのログをすべて削除します。元に戻せません。よろしいですか?\n(掲示板の一覧と履歴は残ります)")
                                .setPositiveButton("削除する", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d2, int w2) {
                                        Worker.gen++;
                                        int n = store.deleteMatching("thr_", ".log");
                                        store.deleteMatching("thr_", ".lnk");
                                        store.deleteMatching("chain_", ".txt");
                                        log = new Store.Log();
                                        shownTid = "";
                                        postAdapter.notifyDataSetChanged();
                                        tvHead.setText("");
                                        fillList();
                                        setStatus("ログ " + n + "件を削除しました");
                                    }
                                }).setNegativeButton("やめる", null).show();
                    }
                })
                .setNeutralButton("やめる", null).show();
    }

    // ------------------------------------------------------------ board tree dialog
    private void showTree() {
        if (treeDlg == null) {
            treeDlg = new Dialog(this, android.R.style.Theme_Holo_Light_NoActionBar);
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Color.WHITE);
            treeFilter = new EditText(this);
            treeFilter.setSingleLine(true);
            treeFilter.setHint("掲示板・地域を検索");
            treeFilter.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                public void onTextChanged(CharSequence s, int a, int b, int c) { }
                public void afterTextChanged(Editable e) { refreshTree(); }
            });
            root.addView(treeFilter);
            TextView hint = new TextView(this);
            hint.setText("爆サイ.com をタップ: 地域を取得 / 地域をタップ: 開閉(長押し: 掲示板一覧を取得) / 掲示板をタップ: 表示");
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            hint.setPadding(dp(8), 0, dp(8), dp(4));
            root.addView(hint);
            treeList = new ListView(this);
            treeAdapter = new BaseAdapter() {
                public int getCount() { return nodes.size(); }
                public Object getItem(int i) { return nodes.get(i); }
                public long getItemId(int i) { return i; }
                public View getView(int i, View cv, ViewGroup parent) {
                    TextView t = (TextView) cv;
                    if (t == null) {
                        t = new TextView(MainActivity.this);
                        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                        t.setPadding(dp(10), dp(10), dp(10), dp(10));
                    }
                    int[] nd = nodes.get(i);
                    if (nd[0] == 0) t.setText("爆サイ.com  (タップで地域を取得)");
                    else if (nd[0] == 1) {
                        Store.Area a = store.areas.get(nd[1]);
                        t.setText((expanded.contains(a.acode) ? "▼ " : "▶ ") + (a.name.length() > 0 ? a.name : "(acode=" + a.acode + ")"));
                    } else t.setText("      " + store.boards.get(nd[1]).name);
                    t.setTypeface(nd[0] == 2 ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
                    return t;
                }
            };
            treeList.setAdapter(treeAdapter);
            treeList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                public void onItemClick(AdapterView<?> a, View v, int pos, long id) {
                    int[] nd = nodes.get(pos);
                    if (nd[0] == 0) { startTopFetch(); treeDlg.dismiss(); }
                    else if (nd[0] == 1) {
                        int ac = store.areas.get(nd[1]).acode;
                        if (expanded.contains(ac)) expanded.remove(ac); else expanded.add(ac);
                        boolean any = false;
                        for (Store.Board b : store.boards) if (Store.pathNum(b.path, "acode=") == ac) { any = true; break; }
                        refreshTree();
                        if (!any && expanded.contains(ac)) { startAreaFetch(ac); treeDlg.dismiss(); }
                    } else { treeDlg.dismiss(); loadBoard(nd[1]); }
                }
            });
            treeList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
                public boolean onItemLongClick(AdapterView<?> a, View v, int pos, long id) {
                    int[] nd = nodes.get(pos);
                    if (nd[0] == 1) { startAreaFetch(store.areas.get(nd[1]).acode); treeDlg.dismiss(); }
                    return true;
                }
            });
            root.addView(treeList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            treeDlg.setContentView(root);
        }
        refreshTree();
        treeDlg.show();
    }

    private void refreshTree() {
        if (treeDlg == null) return;
        String flt = fold(treeFilter.getText().toString());
        nodes.clear();
        nodes.add(new int[] {0, 0});
        List<Integer> order = store.boardOrder();
        List<Integer> areaOrder = new ArrayList<Integer>();
        for (int i = 0; i < store.areas.size(); i++) areaOrder.add(i);
        java.util.Collections.sort(areaOrder, new java.util.Comparator<Integer>() {
            public int compare(Integer x, Integer y) { return store.areas.get(x).acode - store.areas.get(y).acode; }
        });
        for (int ai : areaOrder) {
            Store.Area a = store.areas.get(ai);
            boolean areaMatch = flt.length() == 0 || fold(a.name).contains(flt);
            List<Integer> bl = new ArrayList<Integer>();
            for (int bi : order) {
                Store.Board b = store.boards.get(bi);
                if (Store.pathNum(b.path, "acode=") != a.acode) continue;
                if (flt.length() == 0 || areaMatch || fold(b.name).contains(flt) || fold(b.area).contains(flt)) bl.add(bi);
            }
            if (flt.length() > 0 && !areaMatch && bl.isEmpty()) continue;
            nodes.add(new int[] {1, ai});
            if (flt.length() > 0 || expanded.contains(a.acode)) for (int bi : bl) nodes.add(new int[] {2, bi});
        }
        /* boards whose area is not registered */
        for (int bi : order) {
            Store.Board b = store.boards.get(bi);
            if (store.areaFind(Store.pathNum(b.path, "acode=")) >= 0) continue;
            if (flt.length() == 0 || fold(b.name).contains(flt) || fold(b.area).contains(flt)) nodes.add(new int[] {2, bi});
        }
        treeAdapter.notifyDataSetChanged();
    }
}
