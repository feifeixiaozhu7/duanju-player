package aiko.duanju;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Outline;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.URL;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLDecoder;
import javax.net.ssl.SSLSocketFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    // Theme colors (mutable; switched by applyTheme). Player overlay uses
    // WHITE/PSUB constants so it stays readable on video in both themes.
    static int BG = Color.parseColor("#0B0B10");
    static int CARD = Color.parseColor("#1B1B24");
    static int CARD2 = Color.parseColor("#262633");
    static final int ACCENT = Color.parseColor("#FE2C55");
    static int TEXT = Color.parseColor("#FFFFFF");
    static int SUB = Color.parseColor("#B8B8C4");
    static final int WHITE = Color.parseColor("#FFFFFF");
    static final int PSUB = Color.parseColor("#B8B8C4");
    boolean lightTheme = false;
    static final String[] VIDEO_EXT = {".mp4", ".mkv", ".mov", ".avi", ".webm", ".m4v", ".ts", ".flv", ".wmv", ".mpg", ".mpeg", ".3gp"};

    SharedPreferences prefs;
    ExecutorService io = Executors.newFixedThreadPool(3);
    Handler ui = new Handler(Looper.getMainLooper());
    FrameLayout root;

    static class Source {
        String id, name, url, user, pass;
        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("name", name); o.put("url", url); o.put("user", user); o.put("pass", pass);
            return o;
        }
        static Source fromJson(JSONObject o) {
            Source s = new Source();
            s.id = o.optString("id"); s.name = o.optString("name"); s.url = o.optString("url");
            s.user = o.optString("user"); s.pass = o.optString("pass");
            return s;
        }
    }

    static class Entry {
        String name, href; boolean dir; long size;
        Entry(String n, String h, boolean d, long s) { name = n; href = h; dir = d; size = s; }
    }

    static class Item {
        String name, url, sourceId;
        Item(String n, String u, String s) { name = n; url = u; sourceId = s; }
        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject(); o.put("name", name); o.put("url", url); o.put("sourceId", sourceId); return o;
        }
        static Item fromJson(JSONObject o) { return new Item(o.optString("name"), o.optString("url"), o.optString("sourceId")); }
    }

    static class Playlist {
        String id, name; List<Item> items = new ArrayList<Item>();
    }

    String screen = "home";
    List<Source> sources = new ArrayList<Source>();
    List<Playlist> playlists = new ArrayList<Playlist>();

    // browse state
    Source curSource; String curPath; List<Entry> curEntries = new ArrayList<Entry>();
    // Remote per-folder progress (.duanju.meta inside each WebDAV folder)
    static final String META_FILE = ".duanju.meta";
    static class FolderMeta {
        List<String> playlist = new ArrayList<String>();
        String currentName; int currentIndex; long positionMs; long durationMs; long updatedAt;
    }
    final Map<String, FolderMeta> metaCache = Collections.synchronizedMap(new HashMap<String, FolderMeta>());
    final Set<String> metaWarned = new HashSet<String>(); // folders already warned this session
    java.util.concurrent.ExecutorService metaIo = Executors.newSingleThreadExecutor();
    String pendingMetaKey; byte[] pendingMetaBody; Source pendingMetaSource; String pendingMetaUrl;
    boolean metaWriteScheduled = false;
    long lastMetaWrite = 0;
    boolean sortAsc = true; boolean selectMode = false;
    List<Item> selected = new ArrayList<Item>();
    List<String> pathStack = new ArrayList<String>();

    // player state
    List<Item> playList = new ArrayList<Item>(); int playIndex = -1;
    String playContext = ""; // folder path or playlist id, for resume
    // Media3 player pool: one ExoPlayer each for prev / current / next episode,
    // so neighbours are pre-buffered and pre-rendered to their first frame.
    final Map<Integer, ExoPlayer> pool = new HashMap<Integer, ExoPlayer>();
    final Map<Integer, PageHolder> holders = new HashMap<Integer, PageHolder>();
    final Map<Integer, long[]> epPositions = new HashMap<Integer, long[]>(); // index -> {pos, dur}
    final Map<Integer, int[]> epVideoSize = new HashMap<Integer, int[]>();  // index -> {w, h}
    final Map<String, String> authByUrl = new HashMap<String, String>();     // url -> Authorization header
    ViewPager2 pager; boolean pagerSyncing = false;
    static SimpleCache mediaCache;
    boolean wantPlay = true;
    int videoW = 0, videoH = 0; boolean fullscreen = false;
    float speed = 1.0f; int pendingSeek = 0;
    TextView titleTv, epTv, timeTv, playBtn, fsBtn, speedBtn, gestureTv, swapBtn;
    FrameLayout miniBar; View miniFill;
    SeekBar seek; ProgressBar loading; FrameLayout playerRoot; View controls, topBar;
    Runnable hideControlsRun; boolean controlsVisible = true;
    boolean seeking = false; long lastSave = 0;
    Runnable ticker;

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    void applyTheme() {
        if (lightTheme) {
            BG = Color.parseColor("#FFFFFF");
            CARD = Color.parseColor("#F2F2F7");
            CARD2 = Color.parseColor("#E4E4EC");
            TEXT = Color.parseColor("#16161C");
            SUB = Color.parseColor("#6B6B78");
        } else {
            BG = Color.parseColor("#0B0B10");
            CARD = Color.parseColor("#1B1B24");
            CARD2 = Color.parseColor("#262633");
            TEXT = Color.parseColor("#FFFFFF");
            SUB = Color.parseColor("#B8B8C4");
        }
        if (root != null) root.setBackgroundColor(BG);
        applyWindowTheme();
    }

    void applyWindowTheme() {
        boolean player = "player".equals(screen);
        getWindow().setStatusBarColor(player ? Color.BLACK : BG);
        getWindow().setNavigationBarColor(player ? Color.BLACK : BG);
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        if (!player && lightTheme) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    AlertDialog.Builder dialogBuilder() {
        return new AlertDialog.Builder(this, lightTheme
                ? android.R.style.Theme_Material_Light_Dialog_Alert
                : android.R.style.Theme_Material_Dialog_Alert);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        AppLog.init(this);
        AppLog.log("APP", "start version=" + AppLog.versionInfo());
        prefs = getSharedPreferences("duanju", Context.MODE_PRIVATE);
        lightTheme = prefs.getBoolean("lightTheme", false);
        loadData();
        applyTheme();
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        setContentView(root);
        // auto resume
        String resume = prefs.getString("resume", "");
        if (!resume.isEmpty()) {
            try {
                JSONObject o = new JSONObject(resume);
                JSONArray arr = o.getJSONArray("items");
                List<Item> items = new ArrayList<Item>();
                for (int i = 0; i < arr.length(); i++) items.add(Item.fromJson(arr.getJSONObject(i)));
                int idx = o.optInt("index", 0); int pos = o.optInt("pos", 0);
                if (!items.isEmpty() && idx >= 0 && idx < items.size()) {
                    playContext = o.optString("context", "");
                    AppLog.log("RESUME", "auto-resume index=" + idx + "/" + items.size() + " pos=" + pos);
                    startPlayer(items, idx, pos, true);
                    toast("已自动续播");
                    return;
                }
            } catch (Exception e) {
                AppLog.error("RESUME", "auto-resume failed, falling back to home", e);
            }
        }
        showHome();
    }

    // ---------- storage ----------
    void loadData() {
        sources.clear(); playlists.clear();
        try {
            JSONArray a = new JSONArray(prefs.getString("sources", "[]"));
            for (int i = 0; i < a.length(); i++) sources.add(Source.fromJson(a.getJSONObject(i)));
            JSONArray p = new JSONArray(prefs.getString("playlists", "[]"));
            for (int i = 0; i < p.length(); i++) {
                JSONObject o = p.getJSONObject(i); Playlist pl = new Playlist();
                pl.id = o.optString("id"); pl.name = o.optString("name");
                JSONArray it = o.optJSONArray("items");
                if (it != null) for (int j = 0; j < it.length(); j++) pl.items.add(Item.fromJson(it.getJSONObject(j)));
                playlists.add(pl);
            }
        } catch (Exception ignored) {}
        sortAsc = prefs.getBoolean("sortAsc", true);
    }

    void saveData() {
        try {
            JSONArray a = new JSONArray();
            for (Source s : sources) a.put(s.toJson());
            JSONArray p = new JSONArray();
            for (Playlist pl : playlists) {
                JSONObject o = new JSONObject(); o.put("id", pl.id); o.put("name", pl.name);
                JSONArray it = new JSONArray();
                for (Item i : pl.items) it.put(i.toJson());
                o.put("items", it); p.put(o);
            }
            prefs.edit().putString("sources", a.toString()).putString("playlists", p.toString())
                    .putBoolean("sortAsc", sortAsc).apply();
        } catch (Exception ignored) {}
    }

    Source sourceById(String id) {
        for (Source s : sources) if (s.id.equals(id)) return s;
        return null;
    }

    ExoPlayer currentPlayer() { return pool.get(playIndex); }

    void saveResume() {
        if (playList.isEmpty() || playIndex < 0) return;
        try {
            int pos = 0, dur = 0;
            ExoPlayer cp = currentPlayer();
            if (cp != null) {
                pos = (int) Math.max(0, cp.getCurrentPosition());
                long d = cp.getDuration();
                dur = d > 0 ? (int) d : 0;
            } else {
                long[] saved = epPositions.get(playIndex);
                if (saved != null) { pos = (int) saved[0]; dur = (int) saved[1]; }
            }
            if (dur > 0 && pos > dur - 5000) pos = 0;
            JSONObject o = new JSONObject();
            JSONArray arr = new JSONArray();
            for (Item i : playList) arr.put(i.toJson());
            o.put("items", arr); o.put("index", playIndex); o.put("pos", pos); o.put("context", playContext);
            prefs.edit().putString("resume", o.toString()).apply();
        } catch (Exception ignored) {}
    }

    // ---------- ui helpers ----------
    TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** TextView with an outline drawn under the fill, for text over photos. */
    static class StrokeTextView extends TextView {
        int strokeColor = Color.TRANSPARENT;
        float strokeWidthPx = 0;
        StrokeTextView(Context c) { super(c); }
        void setStroke(int color, float widthPx) {
            strokeColor = color; strokeWidthPx = widthPx; invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            if (strokeWidthPx <= 0 || Color.alpha(strokeColor) == 0) {
                super.onDraw(canvas); return;
            }
            Paint p = getPaint();
            int fill = getCurrentTextColor();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(strokeWidthPx);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(strokeColor);
            super.onDraw(canvas);
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            super.onDraw(canvas);
        }
    }

    StrokeTextView stv(String s, int sp, int color, boolean bold) {
        StrokeTextView t = new StrokeTextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius));
        return g;
    }

    GradientDrawable roundStroke(int color, int radius, int strokeColor, int strokeDp) {
        GradientDrawable g = round(color, radius);
        g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    Button btn(String s, int bg, int fg) {
        Button b = new Button(this);
        b.setText(s); b.setTextColor(bg == ACCENT ? WHITE : fg); b.setTextSize(14);
        b.setBackground(round(bg, 10)); b.setAllCaps(false);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        return b;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    String fmtTime(int ms) {
        int s = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    String fmtSize(long n) {
        if (n <= 0) return "";
        if (n < 1024 * 1024) return (n / 1024) + " KB";
        if (n < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", n / 1048576.0);
        return String.format(Locale.US, "%.2f GB", n / 1073741824.0);
    }

    static boolean isVideo(String name) {
        String n = name.toLowerCase(Locale.US);
        for (String e : VIDEO_EXT) if (n.endsWith(e)) return true;
        return false;
    }

    static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int i2 = i, j2 = j;
                while (i2 < a.length() && Character.isDigit(a.charAt(i2))) i2++;
                while (j2 < b.length() && Character.isDigit(b.charAt(j2))) j2++;
                String na = a.substring(i, i2).replaceFirst("^0+", "");
                String nb = b.substring(j, j2).replaceFirst("^0+", "");
                if (na.length() != nb.length()) return na.length() - nb.length();
                int c = na.compareTo(nb);
                if (c != 0) return c;
                i = i2; j = j2;
            } else {
                int c = Character.toLowerCase(ca) - Character.toLowerCase(cb);
                if (c != 0) return c;
                i++; j++;
            }
        }
        return a.length() - b.length();
    }

    // ---------- WebDAV ----------
    String authHeader(Source s) {
        if (s.user == null || s.user.isEmpty()) return null;
        String raw = s.user + ":" + (s.pass == null ? "" : s.pass);
        return "Basic " + Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    String joinUrl(String base, String href) {
        try {
            URL u = new URL(new URL(base), href);
            return u.toString();
        } catch (Exception e) { return href; }
    }

    List<Entry> propfind(Source s, String url) throws Exception {
        String target = url;
        for (int hop = 0; hop < 5; hop++) {
            byte[] reqBody = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<propfind xmlns=\"DAV:\"><prop><displayname/><resourcetype/><getcontentlength/></prop></propfind>")
                    .getBytes(StandardCharsets.UTF_8);
            RawResponse r = rawRequest("PROPFIND", s, target, reqBody, "application/xml; charset=utf-8", true);
            if (r.code == 301 || r.code == 302 || r.code == 307 || r.code == 308) {
                String loc = r.headers.get("location");
                if (loc == null) throw new Exception("服务器重定向异常");
                target = joinUrl(target, loc);
                continue;
            }
            if (r.code == 401 || r.code == 403) throw new Exception("认证失败，请检查用户名和密码");
            if (r.code < 200 || r.code >= 300) throw new Exception("服务器返回 " + r.code);
            return parsePropfind(r.body, target);
        }
        throw new Exception("重定向次数过多");
    }

    static class RawResponse {
        int code; Map<String, String> headers = new HashMap<String, String>(); String body = "";
        byte[] bodyBytes = new byte[0];
    }

    // Android 的 HttpURLConnection 不允许 PROPFIND 方法，所以自己发 HTTP 请求
    // (also used for GET/PUT of the per-folder progress file).
    RawResponse rawRequest(String method, Source s, String urlStr, byte[] bodyBytes,
                           String contentType, boolean depthOne) throws Exception {
        URL u = new URL(urlStr);
        boolean https = u.getProtocol().equalsIgnoreCase("https");
        int port = u.getPort() >= 0 ? u.getPort() : (https ? 443 : 80);
        String path = u.getPath() == null || u.getPath().isEmpty() ? "/" : u.getPath();
        if (u.getQuery() != null) path += "?" + u.getQuery();
        Socket sock = https ? SSLSocketFactory.getDefault().createSocket() : new Socket();
        sock.connect(new InetSocketAddress(u.getHost(), port), 12000);
        sock.setSoTimeout(20000);
        StringBuilder req = new StringBuilder();
        req.append(method).append(" ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(u.getHost());
        if (u.getPort() >= 0) req.append(":").append(port);
        req.append("\r\n");
        if (depthOne) req.append("Depth: 1\r\n");
        if (contentType != null) req.append("Content-Type: ").append(contentType).append("\r\n");
        req.append("Content-Length: ").append(bodyBytes == null ? 0 : bodyBytes.length).append("\r\n");
        String auth = authHeader(s);
        if (auth != null) req.append("Authorization: ").append(auth).append("\r\n");
        req.append("User-Agent: DuanjuPlayer/2.2\r\n");
        req.append("Connection: close\r\n\r\n");
        OutputStream os = sock.getOutputStream();
        os.write(req.toString().getBytes(StandardCharsets.UTF_8));
        if (bodyBytes != null) os.write(bodyBytes);
        os.flush();
        BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
        RawResponse r = new RawResponse();
        String statusLine = readLine(in);
        if (statusLine == null) { sock.close(); throw new Exception("服务器无响应"); }
        String[] parts = statusLine.split(" ");
        r.code = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int i = line.indexOf(':');
            if (i > 0) r.headers.put(line.substring(0, i).trim().toLowerCase(Locale.US),
                    line.substring(i + 1).trim());
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        String te = r.headers.get("transfer-encoding");
        String cl = r.headers.get("content-length");
        if (te != null && te.toLowerCase(Locale.US).contains("chunked")) {
            while (true) {
                String sizeLine = readLine(in);
                if (sizeLine == null) break;
                int semi = sizeLine.indexOf(';');
                if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
                int n = Integer.parseInt(sizeLine.trim(), 16);
                if (n == 0) { readLine(in); break; }
                copyN(in, buf, n);
                readLine(in); // trailing CRLF
            }
        } else if (cl != null) {
            copyN(in, buf, Long.parseLong(cl.trim()));
        } else {
            byte[] tmp = new byte[8192]; int n;
            while ((n = in.read(tmp)) >= 0) buf.write(tmp, 0, n);
        }
        sock.close();
        r.body = new String(buf.toByteArray(), StandardCharsets.UTF_8);
        r.bodyBytes = buf.toByteArray();
        return r;
    }

    String readLine(BufferedInputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c; boolean any = false;
        while ((c = in.read()) >= 0) {
            any = true;
            if (c == '\n') break;
            if (c != '\r') b.write(c);
        }
        if (!any && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    void copyN(InputStream in, ByteArrayOutputStream out, long n) throws Exception {
        byte[] tmp = new byte[8192]; long left = n;
        while (left > 0) {
            int r = in.read(tmp, 0, (int) Math.min(tmp.length, left));
            if (r < 0) break;
            out.write(tmp, 0, r); left -= r;
        }
    }

    List<Entry> parsePropfind(String xml, String reqUrl) throws Exception {
        List<Entry> out = new ArrayList<Entry>();
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        f.setNamespaceAware(true);
        XmlPullParser p = f.newPullParser();
        p.setInput(new StringReader(xml));
        String href = null, name = null; boolean dir = false; long size = 0;
        String tag = "";
        int ev = p.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                tag = p.getName() == null ? "" : p.getName().toLowerCase(Locale.US);
                if (tag.equals("response")) { href = null; name = null; dir = false; size = 0; }
                if (tag.equals("collection")) dir = true;
            } else if (ev == XmlPullParser.TEXT) {
                String t = p.getText() == null ? "" : p.getText().trim();
                if (tag.equals("href")) href = t;
                else if (tag.equals("displayname")) name = t;
                else if (tag.equals("getcontentlength")) { try { size = Long.parseLong(t); } catch (Exception ignored) {} }
            } else if (ev == XmlPullParser.END_TAG) {
                String et = p.getName() == null ? "" : p.getName().toLowerCase(Locale.US);
                if (et.equals("response") && href != null) {
                    String full = joinUrl(reqUrl, href);
                    if (!samePath(full, reqUrl)) {
                        String n = name;
                        if (n == null || n.isEmpty()) n = lastSegment(full);
                        try { n = URLDecoder.decode(n, "UTF-8"); } catch (Exception ignored) {}
                        out.add(new Entry(n, full, dir, size));
                    }
                }
                tag = "";
            }
            ev = p.next();
        }
        return out;
    }

    boolean samePath(String a, String b) {
        try {
            String pa = new URL(a).getPath(), pb = new URL(b).getPath();
            if (pa.endsWith("/")) pa = pa.substring(0, pa.length() - 1);
            if (pb.endsWith("/")) pb = pb.substring(0, pb.length() - 1);
            return pa.equals(pb);
        } catch (Exception e) { return a.equals(b); }
    }

    String lastSegment(String url) {
        try {
            String path = new URL(url).getPath();
            if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            int i = path.lastIndexOf('/');
            return i >= 0 ? path.substring(i + 1) : path;
        } catch (Exception e) { return url; }
    }


    // ---------- remote per-folder progress (.duanju.meta) ----------
    // Private format: "DUANJU1\n" + Base64(JSON). Stored inside the WebDAV
    // folder itself so progress survives app reinstall; names only, no
    // credentials. Hidden from the browse list (non-video files are filtered).
    String metaKey(Source s, String folderPath) { return s.id + "|" + folderPath; }

    String metaUrl(String folderPath) {
        return (folderPath.endsWith("/") ? folderPath : folderPath + "/") + META_FILE;
    }

    byte[] encodeMeta(FolderMeta m) throws Exception {
        JSONObject o = new JSONObject();
        o.put("magic", "duanju-meta");
        o.put("version", 1);
        JSONArray pl = new JSONArray();
        for (String n : m.playlist) pl.put(n);
        o.put("playlist", pl);
        JSONObject cur = new JSONObject();
        cur.put("name", m.currentName == null ? "" : m.currentName);
        cur.put("index", m.currentIndex);
        cur.put("positionMs", m.positionMs);
        cur.put("durationMs", m.durationMs);
        o.put("current", cur);
        o.put("updatedAt", m.updatedAt);
        String b64 = Base64.encodeToString(o.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        return ("DUANJU1\n" + b64 + "\n").getBytes(StandardCharsets.UTF_8);
    }

    FolderMeta decodeMeta(String text) {
        try {
            String s = text.trim();
            if (s.startsWith("DUANJU1")) {
                s = s.substring("DUANJU1".length()).trim();
                s = new String(Base64.decode(s, Base64.DEFAULT), StandardCharsets.UTF_8);
            }
            JSONObject o = new JSONObject(s);
            if (!"duanju-meta".equals(o.optString("magic"))) return null;
            FolderMeta m = new FolderMeta();
            JSONArray pl = o.optJSONArray("playlist");
            if (pl != null) for (int i = 0; i < pl.length(); i++) m.playlist.add(pl.optString(i));
            JSONObject cur = o.optJSONObject("current");
            if (cur != null) {
                m.currentName = cur.optString("name");
                m.currentIndex = cur.optInt("index", 0);
                m.positionMs = cur.optLong("positionMs", 0);
                m.durationMs = cur.optLong("durationMs", 0);
            }
            m.updatedAt = o.optLong("updatedAt", 0);
            return m;
        } catch (Exception e) {
            AppLog.error("META", "decode failed", e);
            return null;
        }
    }

    /** Blocking; call from io thread. Returns meta or null. */
    FolderMeta fetchMeta(Source s, String folderPath) {
        try {
            String target = metaUrl(folderPath);
            for (int hop = 0; hop < 5; hop++) {
                RawResponse r = rawRequest("GET", s, target, null, null, false);
                if (r.code == 301 || r.code == 302 || r.code == 307 || r.code == 308) {
                    String loc = r.headers.get("location");
                    if (loc == null) return null;
                    target = joinUrl(target, loc);
                    continue;
                }
                if (r.code < 200 || r.code >= 300) {
                    AppLog.log("META", "fetch " + folderPath + " -> HTTP " + r.code);
                    return null;
                }
                FolderMeta m = decodeMeta(r.body);
                if (m != null) AppLog.log("META", "loaded history folder=" + folderPath
                        + " current=" + m.currentName + " index=" + m.currentIndex + " pos=" + m.positionMs);
                return m;
            }
        } catch (Exception e) {
            AppLog.error("META", "fetch failed folder=" + folderPath, e);
        }
        return null;
    }

    /** Coalesced async PUT; only the latest pending write per call burst runs. */
    void writeMetaAsync(Source s, String folderPath, FolderMeta m) {
        if (s == null || folderPath == null || m == null) return;
        m.updatedAt = System.currentTimeMillis();
        metaCache.put(metaKey(s, folderPath), m);
        final byte[] body;
        try { body = encodeMeta(m); } catch (Exception e) { return; }
        synchronized (this) {
            pendingMetaKey = metaKey(s, folderPath);
            pendingMetaSource = s;
            pendingMetaUrl = metaUrl(folderPath);
            pendingMetaBody = body;
            if (metaWriteScheduled) return;
            metaWriteScheduled = true;
        }
        metaIo.execute(() -> {
            while (true) {
                String key, url; Source src; byte[] data;
                synchronized (MainActivity.this) {
                    key = pendingMetaKey; url = pendingMetaUrl;
                    src = pendingMetaSource; data = pendingMetaBody;
                    pendingMetaBody = null;
                }
                if (data == null) {
                    synchronized (MainActivity.this) { metaWriteScheduled = false; }
                    return;
                }
                String error = null;
                try {
                    String target = url;
                    for (int hop = 0; hop < 5; hop++) {
                        RawResponse r = rawRequest("PUT", src, target, data,
                                "application/octet-stream", false);
                        if (r.code == 301 || r.code == 302 || r.code == 307 || r.code == 308) {
                            String loc = r.headers.get("location");
                            if (loc == null) { error = "重定向异常"; break; }
                            target = joinUrl(target, loc);
                            continue;
                        }
                        if (r.code < 200 || r.code >= 300) error = "HTTP " + r.code;
                        break;
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                }
                if (error != null) {
                    AppLog.log("META", "write failed folder=" + url + " error=" + error);
                    if (!metaWarned.contains(key)) {
                        metaWarned.add(key);
                        ui.post(() -> toast("无法把播放进度写入该文件夹（可能没有写入权限），进度仅保存在本机"));
                    }
                } else {
                    AppLog.log("META", "wrote progress folder=" + url);
                }
            }
        });
    }

    /** Snapshot current folder playback into remote meta (folder context only). */
    void saveFolderMeta() {
        if (playContext == null || !playContext.startsWith("folder:")) return;
        if (playList.isEmpty() || playIndex < 0 || playIndex >= playList.size()) return;
        try {
            String rest = playContext.substring("folder:".length());
            int sep = rest.indexOf(':');
            Source s = sourceById(rest.substring(0, sep));
            String folderPath = rest.substring(sep + 1);
            if (s == null) return;
            FolderMeta m = new FolderMeta();
            for (Item it : playList) m.playlist.add(it.name);
            m.currentName = playList.get(playIndex).name;
            m.currentIndex = playIndex;
            ExoPlayer cp = currentPlayer();
            if (cp != null) {
                m.positionMs = Math.max(0, cp.getCurrentPosition());
                long d = cp.getDuration();
                m.durationMs = d > 0 ? d : 0;
            } else {
                long[] saved = epPositions.get(playIndex);
                if (saved != null) { m.positionMs = saved[0]; m.durationMs = saved[1]; }
            }
            if (m.durationMs > 0 && m.positionMs > m.durationMs - 3000) m.positionMs = m.durationMs;
            lastMetaWrite = System.currentTimeMillis();
            writeMetaAsync(s, folderPath, m);
        } catch (Exception e) {
            AppLog.error("META", "saveFolderMeta failed", e);
        }
    }

    boolean hasHistory(FolderMeta m) {
        return m != null && m.currentName != null && !m.currentName.isEmpty()
                && (m.currentIndex > 0 || m.positionMs > 5000);
    }

    /** Folder play entry: prompt to resume from remote history if present.
     *  Clicking the highlighted last-played episode resumes directly with
     *  no prompt; play-all and other episodes keep the prompt. */
    void playFromFolder(List<Item> selectedItems, int selectedIndex, boolean fromPlayAll) {
        FolderMeta m = (curSource == null) ? null : metaCache.get(metaKey(curSource, curPath));
        playContext = "folder:" + curSource.id + ":" + curPath;
        if (!hasHistory(m)) {
            startPlayer(selectedItems, selectedIndex, 0, true);
            return;
        }
        if (!fromPlayAll && selectedIndex >= 0 && selectedIndex < selectedItems.size()
                && selectedItems.get(selectedIndex).name.equals(m.currentName)) {
            AppLog.log("META", "direct resume from highlighted episode " + m.currentName);
            resumeFromMeta(m, selectedItems, selectedIndex);
            return;
        }
        String when = m.updatedAt > 0 ? new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US)
                .format(new java.util.Date(m.updatedAt)) : "";
        String msg = "上次播放到：第 " + (m.currentIndex + 1) + " 集 " + m.currentName
                + "\n进度 " + fmtTime((int) m.positionMs)
                + (m.durationMs > 0 ? " / " + fmtTime((int) m.durationMs) : "")
                + (when.isEmpty() ? "" : "\n更新于 " + when);
        dialogBuilder()
                .setTitle("该文件夹有播放历史")
                .setMessage(msg)
                .setPositiveButton("续播", (d, w) -> resumeFromMeta(m, selectedItems, selectedIndex))
                .setNegativeButton("播放所选", (d, w) -> startPlayer(selectedItems, selectedIndex, 0, true))
                .setNeutralButton("取消", null)
                .show();
    }

    void resumeFromMeta(FolderMeta m, List<Item> fallbackItems, int fallbackIndex) {
        // Rebuild playlist from saved names against current folder contents,
        // so newly added episodes of an updating drama are included after.
        Map<String, Item> byName = new HashMap<String, Item>();
        for (Item it : folderItems()) byName.put(it.name, it);
        List<Item> items = new ArrayList<Item>();
        for (String n : m.playlist) {
            Item it = byName.remove(n);
            if (it != null) items.add(it);
        }
        // Append any folder videos not in the saved list (new episodes),
        // in current folder order.
        for (Item it : folderItems()) if (byName.containsKey(it.name)) items.add(it);
        if (items.isEmpty()) {
            startPlayer(fallbackItems, fallbackIndex, 0, true);
            return;
        }
        int idx = -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i).name.equals(m.currentName)) idx = i;
        if (idx < 0) idx = Math.max(0, Math.min(m.currentIndex, items.size() - 1));
        long pos = m.positionMs;
        // Finished that episode last time: continue with the next one if any.
        if (m.durationMs > 0 && pos >= m.durationMs - 3000) {
            if (idx < items.size() - 1) { idx++; pos = 0; }
            else pos = 0;
        }
        AppLog.log("META", "resume index=" + idx + "/" + items.size() + " pos=" + pos);
        startPlayer(items, idx, (int) pos, true);
    }

    // ---------- home ----------
    void showHome() {
        screen = "home";
        applyWindowTheme();
        stopPlayer();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout page = col();
        page.setPadding(dp(18), dp(28), dp(18), dp(28));
        TextView title = tv("短剧播放器", 28, TEXT, true);
        page.addView(title);
        TextView sub = tv("连接电脑上的 WebDAV，竖屏刷短剧", 14, SUB, false);
        sub.setPadding(0, dp(4), 0, dp(20));
        page.addView(sub);

        String resume = prefs.getString("resume", "");
        if (!resume.isEmpty()) {
            try {
                JSONObject o = new JSONObject(resume);
                JSONArray arr = o.getJSONArray("items");
                int idx = o.optInt("index", 0);
                if (arr.length() > 0 && idx < arr.length()) {
                    Item it = Item.fromJson(arr.getJSONObject(idx));
                    FrameLayout card = new FrameLayout(this);
                    card.setBackground(round(CARD, 14));
                    card.setClipToOutline(true);
                    card.setOutlineProvider(new ViewOutlineProvider() {
                        @Override public void getOutline(View v, Outline outline) {
                            outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
                        }
                    });
                    ImageView bgImg = new ImageView(this);
                    bgImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    card.addView(bgImg, new FrameLayout.LayoutParams(-1, -1));
                    // No blur, no dark shade: clear screenshot, text gets an
                    // outline colored from the screenshot (see loadResumeThumb).
                    // Until the frame loads (or if it fails) text uses theme
                    // colors on the plain card background.
                    LinearLayout cardText = col();
                    cardText.setPadding(dp(16), dp(14), dp(16), dp(14));
                    StrokeTextView label = stv("继续观看", 13, ACCENT, true);
                    cardText.addView(label);
                    StrokeTextView n = stv(it.name, 17, TEXT, true); n.setPadding(0, dp(4), 0, dp(2)); cardText.addView(n);
                    StrokeTextView info = stv("第 " + (idx + 1) + " / " + arr.length() + " 集 · 已播放 " + fmtTime(o.optInt("pos", 0)), 13, SUB, false);
                    cardText.addView(info);
                    card.addView(cardText, new FrameLayout.LayoutParams(-1, -2));
                    loadResumeThumb(bgImg, it, o.optInt("pos", 0), label, n, info);
                    final int fIdx = idx; final int fPos = o.optInt("pos", 0);
                    final String fCtx = o.optString("context", "");
                    final List<Item> resumeItems = new ArrayList<Item>();
                    for (int i = 0; i < arr.length(); i++) resumeItems.add(Item.fromJson(arr.getJSONObject(i)));
                    card.setOnClickListener(v -> {
                        playContext = fCtx;
                        startPlayer(resumeItems, fIdx, fPos, true);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = dp(18); page.addView(card, lp);
                }
            } catch (Exception ignored) {}
        }

        String lastFolder = prefs.getString("lastFolder", "");
        if (lastFolder.isEmpty()) {
            // derive from resume context for users upgrading from older versions
            try {
                JSONObject ro = new JSONObject(prefs.getString("resume", "{}"));
                String ctx = ro.optString("context", "");
                if (ctx.startsWith("folder:")) {
                    String rest = ctx.substring("folder:".length());
                    int sep = rest.indexOf(':');
                    String sid = rest.substring(0, sep), path = rest.substring(sep + 1);
                    Source s0 = sourceById(sid);
                    String title0 = (s0 != null && path.equals(s0.url)) ? s0.name : lastSegment(path);
                    try { title0 = URLDecoder.decode(title0, "UTF-8"); } catch (Exception ignored) {}
                    JSONObject lf0 = new JSONObject();
                    lf0.put("sourceId", sid); lf0.put("path", path); lf0.put("title", title0);
                    lastFolder = lf0.toString();
                }
            } catch (Exception ignored) {}
        }
        if (!lastFolder.isEmpty()) {
            try {
                JSONObject lf = new JSONObject(lastFolder);
                Source ls = sourceById(lf.optString("sourceId"));
                if (ls != null) {
                    LinearLayout card = row();
                    card.setBackground(round(CARD, 14)); card.setPadding(dp(16), dp(14), dp(16), dp(14));
                    LinearLayout info = col();
                    info.addView(tv("上次目录", 13, ACCENT, true));
                    TextView fn = tv(lf.optString("title", ls.name), 17, TEXT, true);
                    fn.setPadding(0, dp(4), 0, dp(2)); info.addView(fn);
                    info.addView(tv(ls.name + " · 点击进入上次播放的文件夹", 13, SUB, false));
                    card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
                    card.addView(tv("›", 22, SUB, false));
                    final String fPath = lf.optString("path");
                    card.setOnClickListener(v -> {
                        curSource = ls; pathStack.clear(); selectMode = false; selected.clear();
                        loadFolder(fPath);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = dp(18); page.addView(card, lp);
                }
            } catch (Exception ignored) {}
        }

        LinearLayout head = row();
        head.addView(tv("视频源", 19, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button add = btn("＋ 添加", ACCENT, TEXT);
        add.setOnClickListener(v -> editSource(null));
        head.addView(add);
        page.addView(head);

        if (sources.isEmpty()) {
            TextView empty = tv("还没有视频源。点「添加」，填入电脑上 WebDAV 服务的地址\n（例如 http://192.168.1.10:5244/dav/），即可浏览短剧文件夹。", 14, SUB, false);
            empty.setPadding(0, dp(14), 0, dp(14));
            page.addView(empty);
        }
        for (Source s : sources) {
            LinearLayout card = row();
            card.setBackground(round(CARD, 14)); card.setPadding(dp(16), dp(14), dp(10), dp(14));
            LinearLayout info = col();
            info.addView(tv(s.name, 17, TEXT, true));
            TextView u = tv(s.url, 13, SUB, false); u.setSingleLine(true); info.addView(u);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            Button more = btn("⋯", CARD2, TEXT);
            more.setOnClickListener(v -> sourceMenu(s));
            card.addView(more);
            card.setOnClickListener(v -> openSource(s));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10); page.addView(card, lp);
        }

        TextView ph = tv("我的播放列表", 19, TEXT, true);
        ph.setPadding(0, dp(26), 0, dp(4));
        page.addView(ph);
        if (playlists.isEmpty()) {
            TextView empty = tv("在文件夹里点「编辑播放列表」，可以挑选视频、调整顺序，保存成自己的列表。", 14, SUB, false);
            empty.setPadding(0, dp(8), 0, dp(8));
            page.addView(empty);
        }
        for (Playlist pl : playlists) {
            LinearLayout card = row();
            card.setBackground(round(CARD, 14)); card.setPadding(dp(16), dp(14), dp(10), dp(14));
            LinearLayout info = col();
            info.addView(tv(pl.name, 17, TEXT, true));
            info.addView(tv(pl.items.size() + " 个视频", 13, SUB, false));
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            Button more = btn("⋯", CARD2, TEXT);
            more.setOnClickListener(v -> playlistMenu(pl));
            card.addView(more);
            card.setOnClickListener(v -> {
                if (pl.items.isEmpty()) { toast("列表是空的"); return; }
                playContext = "playlist:" + pl.id;
                startPlayer(new ArrayList<Item>(pl.items), 0, 0, true);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10); page.addView(card, lp);
        }
        LinearLayout themeCard = row();
        themeCard.setBackground(round(CARD, 14)); themeCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout themeInfo = col();
        themeInfo.addView(tv("白色背景", 17, TEXT, true));
        themeInfo.addView(tv("首页、弹窗、文件夹浏览等界面切换为白色背景", 13, SUB, false));
        themeCard.addView(themeInfo, new LinearLayout.LayoutParams(0, -2, 1));
        Switch themeSwitch = new Switch(this);
        themeSwitch.setChecked(lightTheme);
        themeSwitch.setOnCheckedChangeListener((v, checked) -> {
            lightTheme = checked;
            prefs.edit().putBoolean("lightTheme", checked).apply();
            applyTheme();
            showHome();
        });
        themeCard.addView(themeSwitch);
        themeCard.setOnClickListener(v -> themeSwitch.setChecked(!themeSwitch.isChecked()));
        LinearLayout.LayoutParams themeLp = new LinearLayout.LayoutParams(-1, -2);
        themeLp.topMargin = dp(26); page.addView(themeCard, themeLp);

        LinearLayout logCard = row();
        logCard.setBackground(round(CARD, 14)); logCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout logInfo = col();
        logInfo.addView(tv("日志", 17, TEXT, true));
        logInfo.addView(tv("查看运行与崩溃日志，可复制发给开发者排查问题", 13, SUB, false));
        logCard.addView(logInfo, new LinearLayout.LayoutParams(0, -2, 1));
        logCard.addView(tv("›", 22, SUB, false));
        logCard.setOnClickListener(v -> showLog());
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(-1, -2);
        logLp.topMargin = dp(10); page.addView(logCard, logLp);

        sv.addView(page);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
    }

    void showLog() {
        screen = "log";
        root.removeAllViews();
        LinearLayout page = col();
        LinearLayout head = row();
        head.setPadding(dp(10), dp(16), dp(14), dp(8));
        Button back = btn("‹", CARD, TEXT); back.setTextSize(20);
        back.setOnClickListener(v -> showHome());
        head.addView(back);
        TextView title = tv("日志", 19, TEXT, true);
        title.setPadding(dp(10), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button copy = btn("复制全部", ACCENT, TEXT);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("duanju-log", AppLog.readTail()));
            toast("日志已复制，可粘贴发送");
        });
        head.addView(copy);
        Button clear = btn("清空", CARD2, TEXT);
        clear.setOnClickListener(v -> { AppLog.clear(); showLog(); toast("日志已清空"); });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2); clp.leftMargin = dp(8);
        head.addView(clear, clp);
        page.addView(head);
        ScrollView sv = new ScrollView(this);
        TextView body = tv(AppLog.readTail(), 12, SUB, false);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        body.setPadding(dp(16), dp(8), dp(16), dp(24));
        sv.addView(body);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
    }

    void sourceMenu(Source s) {
        dialogBuilder().setTitle(s.name)
                .setItems(new String[]{"打开", "编辑", "删除"}, (d, w) -> {
                    if (w == 0) openSource(s);
                    else if (w == 1) editSource(s);
                    else dialogBuilder().setTitle("删除视频源？")
                            .setMessage("只删除本机保存的连接信息，不影响电脑上的文件。")
                            .setPositiveButton("删除", (d2, w2) -> { sources.remove(s); saveData(); showHome(); })
                            .setNegativeButton("取消", null).show();
                }).show();
    }

    void editSource(Source existing) {
        LinearLayout form = col();
        form.setPadding(dp(20), dp(10), dp(20), 0);
        EditText name = field("名称（如：家里电脑）", existing == null ? "" : existing.name, false);
        EditText url = field("WebDAV 地址（如 http://192.168.1.10:5244/dav/）", existing == null ? "" : existing.url, false);
        EditText user = field("用户名（没有可留空）", existing == null ? "" : existing.user, false);
        EditText pass = field("密码（没有可留空）", existing == null ? "" : existing.pass, true);
        form.addView(name); form.addView(url); form.addView(user); form.addView(pass);
        AlertDialog dlg = dialogBuilder()
                .setTitle(existing == null ? "添加视频源" : "编辑视频源")
                .setView(form)
                .setPositiveButton("保存", null)
                .setNeutralButton("测试连接", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Source s = readSourceForm(existing, name, url, user, pass);
            if (s == null) return;
            if (existing == null) sources.add(s);
            saveData(); dlg.dismiss(); showHome();
            toast("已保存");
        });
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            Source s = readSourceForm(existing, name, url, user, pass);
            if (s == null) return;
            toast("正在连接…");
            io.execute(() -> {
                try {
                    List<Entry> es = propfind(s, s.url);
                    ui.post(() -> toast("连接成功，共 " + es.size() + " 个项目"));
                } catch (Exception e) {
                    ui.post(() -> toast("连接失败：" + e.getMessage()));
                }
            });
        });
    }

    EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setText(value); e.setTextColor(TEXT); e.setHintTextColor(SUB);
        e.setSingleLine(true);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10); e.setLayoutParams(lp);
        return e;
    }

    Source readSourceForm(Source existing, EditText name, EditText url, EditText user, EditText pass) {
        String u = url.getText().toString().trim();
        if (u.isEmpty()) { toast("请填写 WebDAV 地址"); return null; }
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        try {
            URL parsed = new URL(u);
            String path = parsed.getPath();
            StringBuilder enc = new StringBuilder();
            for (char ch : path.toCharArray()) {
                if (ch < 128) enc.append(ch);
                else for (byte bb : String.valueOf(ch).getBytes(StandardCharsets.UTF_8))
                    enc.append(String.format("%%%02X", bb & 0xFF));
            }
            u = parsed.getProtocol() + "://" + parsed.getAuthority() + enc.toString();
        } catch (Exception ignored) {}
        if (!u.endsWith("/")) u = u + "/";
        Source s = existing == null ? new Source() : existing;
        if (s.id == null || s.id.isEmpty()) s.id = "s" + System.currentTimeMillis();
        s.name = name.getText().toString().trim();
        if (s.name.isEmpty()) s.name = "我的电脑";
        s.url = u; s.user = user.getText().toString().trim(); s.pass = pass.getText().toString();
        return s;
    }

    void playlistMenu(Playlist pl) {
        dialogBuilder().setTitle(pl.name)
                .setItems(new String[]{"播放", "编辑顺序 / 移除", "重命名", "删除"}, (d, w) -> {
                    if (w == 0) {
                        if (!pl.items.isEmpty()) { playContext = "playlist:" + pl.id; startPlayer(new ArrayList<Item>(pl.items), 0, 0, true); }
                    } else if (w == 1) editPlaylistItems(pl);
                    else if (w == 2) {
                        EditText e = field("列表名称", pl.name, false);
                        dialogBuilder().setTitle("重命名").setView(e)
                                .setPositiveButton("保存", (d2, w2) -> {
                                    String n = e.getText().toString().trim();
                                    if (!n.isEmpty()) { pl.name = n; saveData(); showHome(); }
                                }).setNegativeButton("取消", null).show();
                    } else dialogBuilder().setTitle("删除播放列表？")
                            .setPositiveButton("删除", (d2, w2) -> { playlists.remove(pl); saveData(); showHome(); })
                            .setNegativeButton("取消", null).show();
                }).show();
    }

    // ---------- browse ----------
    void openSource(Source s) {
        curSource = s; curPath = s.url; pathStack.clear(); selectMode = false; selected.clear();
        loadFolder(s.url);
    }

    void loadFolder(String url) {
        curPath = url;
        showLoading("正在加载文件夹…");
        io.execute(() -> {
            try {
                List<Entry> es = propfind(curSource, url);
                boolean hasMeta = false;
                for (Entry e : es) if (!e.dir && META_FILE.equals(e.name)) hasMeta = true;
                if (hasMeta) {
                    FolderMeta m = fetchMeta(curSource, url);
                    if (m != null) metaCache.put(metaKey(curSource, url), m);
                    else metaCache.remove(metaKey(curSource, url));
                } else {
                    metaCache.remove(metaKey(curSource, url));
                }
                ui.post(() -> { curEntries = es; showBrowse(); });
            } catch (Exception e) {
                ui.post(() -> showError("加载失败：" + e.getMessage(), () -> loadFolder(url)));
            }
        });
    }

    void showLoading(String msg) {
        root.removeAllViews();
        LinearLayout page = col();
        page.setGravity(Gravity.CENTER);
        ProgressBar pb = new ProgressBar(this);
        page.addView(pb);
        TextView t = tv(msg, 15, SUB, false); t.setPadding(0, dp(14), 0, 0); page.addView(t);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    void showError(String msg, Runnable retry) {
        root.removeAllViews();
        LinearLayout page = col();
        page.setGravity(Gravity.CENTER); page.setPadding(dp(28), 0, dp(28), 0);
        TextView t = tv(msg, 16, TEXT, false); t.setGravity(Gravity.CENTER); page.addView(t);
        Button r = btn("重试", ACCENT, TEXT);
        r.setOnClickListener(v -> retry.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(18); page.addView(r, lp);
        Button back = btn("返回首页", CARD2, TEXT);
        back.setOnClickListener(v -> showHome());
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2);
        lp2.topMargin = dp(10); page.addView(back, lp2);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    List<Entry> sortedEntries() {
        List<Entry> dirs = new ArrayList<Entry>(), vids = new ArrayList<Entry>();
        for (Entry e : curEntries) {
            if (e.dir) dirs.add(e);
            else if (isVideo(e.name)) vids.add(e);
        }
        Comparator<Entry> cmp = (a, b) -> naturalCompare(a.name, b.name) * (sortAsc ? 1 : -1);
        Collections.sort(dirs, cmp); Collections.sort(vids, cmp);
        List<Entry> all = new ArrayList<Entry>(dirs); all.addAll(vids);
        return all;
    }

    List<Item> folderItems() {
        List<Item> items = new ArrayList<Item>();
        for (Entry e : sortedEntries()) if (!e.dir) items.add(new Item(e.name, e.href, curSource.id));
        return items;
    }

    String folderTitle() {
        if (curPath.equals(curSource.url)) return curSource.name;
        String n = lastSegment(curPath);
        try { n = URLDecoder.decode(n, "UTF-8"); } catch (Exception ignored) {}
        return n;
    }

    void showBrowse() {
        screen = "browse";
        root.removeAllViews();
        LinearLayout page = col();
        // header
        LinearLayout head = row();
        head.setPadding(dp(10), dp(16), dp(14), dp(8));
        Button back = btn("‹", CARD, TEXT); back.setTextSize(20);
        back.setOnClickListener(v -> browseBack());
        head.addView(back);
        LinearLayout titles = col();
        titles.setPadding(dp(10), 0, 0, 0);
        TextView t = tv(folderTitle(), 19, TEXT, true); t.setSingleLine(true); titles.addView(t);
        int dirCount = 0, vidCount = 0;
        for (Entry e : curEntries) { if (e.dir) dirCount++; else if (isVideo(e.name)) vidCount++; }
        titles.addView(tv(dirCount + " 个文件夹 · " + vidCount + " 个视频", 13, SUB, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(head);

        // toolbar
        LinearLayout bar = row();
        bar.setPadding(dp(14), dp(4), dp(14), dp(10));
        Button sort = btn(sortAsc ? "名称 ↑" : "名称 ↓", CARD2, TEXT);
        sort.setOnClickListener(v -> { sortAsc = !sortAsc; saveData(); showBrowse(); });
        bar.addView(sort);
        Button playAll = btn("▶ 播放全部", ACCENT, TEXT);
        playAll.setOnClickListener(v -> {
            List<Item> items = folderItems();
            if (items.isEmpty()) { toast("这个文件夹里没有视频"); return; }
            playFromFolder(items, 0, true);
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2); plp.leftMargin = dp(8);
        bar.addView(playAll, plp);
        Button edit = btn(selectMode ? "完成" : "编辑播放列表", CARD2, TEXT);
        edit.setOnClickListener(v -> { selectMode = !selectMode; if (!selectMode) selected.clear(); showBrowse(); });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, -2); elp.leftMargin = dp(8);
        bar.addView(edit, elp);
        page.addView(bar);

        if (selectMode) {
            LinearLayout sel = row();
            sel.setPadding(dp(14), 0, dp(14), dp(10));
            sel.addView(tv("已选 " + selected.size() + " 个（按点选顺序播放）", 14, SUB, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            Button all = btn("全选视频", CARD2, TEXT);
            all.setOnClickListener(v -> { selected = folderItems(); showBrowse(); });
            sel.addView(all);
            Button save = btn("保存为列表", ACCENT, TEXT);
            save.setOnClickListener(v -> saveSelectedAsPlaylist());
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2); slp.leftMargin = dp(8);
            sel.addView(save, slp);
            page.addView(sel);
        }

        ScrollView sv = new ScrollView(this);
        LinearLayout list = col();
        list.setPadding(dp(14), 0, dp(14), dp(24));
        List<Entry> entries = sortedEntries();
        if (entries.isEmpty()) {
            TextView empty = tv("这个文件夹里没有子文件夹和视频文件。", 15, SUB, false);
            empty.setPadding(dp(6), dp(20), 0, 0); list.addView(empty);
        }
        FolderMeta folderMeta = (curSource == null) ? null
                : metaCache.get(metaKey(curSource, curPath));
        for (Entry e : entries) {
            boolean isLastPlayed = !e.dir && hasHistory(folderMeta)
                    && e.name.equals(folderMeta.currentName);
            LinearLayout card = row();
            card.setBackground(isLastPlayed
                    ? roundStroke(Color.parseColor(lightTheme ? "#FDE8EE" : "#3A1622"), 12, ACCENT, 2)
                    : round(CARD, 12));
            card.setPadding(dp(14), dp(13), dp(14), dp(13));
            TextView icon = tv(e.dir ? "📁" : "🎬", 20, TEXT, false);
            card.addView(icon);
            LinearLayout info = col();
            info.setPadding(dp(12), 0, 0, 0);
            TextView n = tv(e.name, 16, TEXT, isLastPlayed); info.addView(n);
            if (isLastPlayed) {
                String prog = "上次播放 · 进度 " + fmtTime((int) folderMeta.positionMs)
                        + (folderMeta.durationMs > 0
                                ? " / " + fmtTime((int) folderMeta.durationMs) : "")
                        + " · 点击直接续播";
                info.addView(tv(prog, 12, Color.parseColor(lightTheme ? "#D81B4C" : "#FF8FA8"), true));
            } else {
                info.addView(tv(e.dir ? "文件夹" : fmtSize(e.size), 12, SUB, false));
            }
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            if (selectMode && !e.dir) {
                int idx = indexOfSelected(e.href);
                TextView badge = tv(idx >= 0 ? String.valueOf(idx + 1) : "＋", 16, idx >= 0 ? ACCENT : SUB, true);
                card.addView(badge);
            } else if (isLastPlayed) {
                TextView badge = tv("上次播放 ▶", 13, ACCENT, true);
                badge.setBackground(round(Color.parseColor(lightTheme ? "#FBD3DE" : "#4A1B2A"), 10));
                badge.setPadding(dp(10), dp(5), dp(10), dp(5));
                card.addView(badge);
            } else {
                card.addView(tv(e.dir ? "›" : "▶", 18, SUB, false));
            }
            card.setOnClickListener(v -> {
                if (e.dir) {
                    pathStack.add(curPath);
                    String next = e.href.endsWith("/") ? e.href : e.href + "/";
                    loadFolder(next);
                } else if (selectMode) {
                    int idx = indexOfSelected(e.href);
                    if (idx >= 0) selected.remove(idx);
                    else selected.add(new Item(e.name, e.href, curSource.id));
                    showBrowse();
                } else {
                    List<Item> items = folderItems();
                    int idx = 0;
                    for (int i = 0; i < items.size(); i++) if (items.get(i).url.equals(e.href)) idx = i;
                    playFromFolder(items, idx, false);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8); list.addView(card, lp);
        }
        sv.addView(list);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    int indexOfSelected(String url) {
        for (int i = 0; i < selected.size(); i++) if (selected.get(i).url.equals(url)) return i;
        return -1;
    }

    void browseBack() {
        if (selectMode) { selectMode = false; selected.clear(); showBrowse(); return; }
        if (!pathStack.isEmpty()) {
            String prev = pathStack.remove(pathStack.size() - 1);
            loadFolder(prev);
        } else showHome();
    }

    void saveSelectedAsPlaylist() {
        if (selected.isEmpty()) { toast("先点选要加入列表的视频"); return; }
        EditText e = field("列表名称（如：" + folderTitle() + "）", folderTitle(), false);
        dialogBuilder().setTitle("保存播放列表").setView(e)
                .setPositiveButton("保存", (d, w) -> {
                    Playlist pl = new Playlist();
                    pl.id = "p" + System.currentTimeMillis();
                    String n = e.getText().toString().trim();
                    pl.name = n.isEmpty() ? folderTitle() : n;
                    pl.items = new ArrayList<Item>(selected);
                    playlists.add(pl); saveData();
                    if (curSource != null && curPath != null) {
                        FolderMeta m = metaCache.get(metaKey(curSource, curPath));
                        if (m == null) m = new FolderMeta();
                        m.playlist = new ArrayList<String>();
                        for (Item it : pl.items) m.playlist.add(it.name);
                        if (m.currentName == null || m.currentName.isEmpty()) {
                            m.currentName = pl.items.get(0).name;
                            m.currentIndex = 0; m.positionMs = 0; m.durationMs = 0;
                        }
                        writeMetaAsync(curSource, curPath, m);
                    }
                    selectMode = false; selected.clear();
                    toast("已保存到「我的播放列表」");
                    showBrowse();
                }).setNegativeButton("取消", null).show();
    }

    void editPlaylistItems(Playlist pl) {
        screen = "edit";
        root.removeAllViews();
        LinearLayout page = col();
        LinearLayout head = row();
        head.setPadding(dp(10), dp(16), dp(14), dp(8));
        Button back = btn("‹", CARD, TEXT); back.setTextSize(20);
        back.setOnClickListener(v -> { saveData(); showHome(); });
        head.addView(back);
        TextView t = tv("编辑：" + pl.name, 19, TEXT, true);
        t.setPadding(dp(10), 0, 0, 0);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(head);
        TextView hint = tv("用 ↑ ↓ 调整播放顺序，✕ 移除。修改会自动保存。", 13, SUB, false);
        hint.setPadding(dp(16), 0, dp(16), dp(10));
        page.addView(hint);
        ScrollView sv = new ScrollView(this);
        LinearLayout list = col();
        list.setPadding(dp(14), 0, dp(14), dp(24));
        for (int i = 0; i < pl.items.size(); i++) {
            final int idx = i;
            Item it = pl.items.get(i);
            LinearLayout card = row();
            card.setBackground(round(CARD, 12));
            card.setPadding(dp(14), dp(10), dp(8), dp(10));
            card.addView(tv((i + 1) + ".", 15, ACCENT, true));
            TextView n = tv(it.name, 15, TEXT, false);
            n.setPadding(dp(8), 0, dp(8), 0);
            card.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            Button up = btn("↑", CARD2, TEXT);
            up.setOnClickListener(v -> {
                if (idx > 0) { Collections.swap(pl.items, idx, idx - 1); saveData(); editPlaylistItems(pl); }
            });
            card.addView(up);
            Button down = btn("↓", CARD2, TEXT);
            down.setOnClickListener(v -> {
                if (idx < pl.items.size() - 1) { Collections.swap(pl.items, idx, idx + 1); saveData(); editPlaylistItems(pl); }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2); dlp.leftMargin = dp(6);
            card.addView(down, dlp);
            Button del = btn("✕", CARD2, TEXT);
            del.setOnClickListener(v -> { pl.items.remove(idx); saveData(); editPlaylistItems(pl); });
            LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(-2, -2); xlp.leftMargin = dp(6);
            card.addView(del, xlp);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8); list.addView(card, lp);
        }
        sv.addView(list);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---------- player (Media3 + ViewPager2) ----------
    void startPlayer(List<Item> items, int index, int pos, boolean autoplay) {
        AppLog.log("PLAYER", "enter index=" + index + "/" + items.size() + " pos=" + pos
                + " context=" + (playContext == null ? "" : playContext.split(":")[0]));
        stopPlayer();
        playList = items; playIndex = index; pendingSeek = pos; wantPlay = autoplay;
        epPositions.clear(); epVideoSize.clear(); authByUrl.clear();
        if (pos > 0) epPositions.put(index, new long[]{pos, 0});
        for (Item it : items) {
            Source s = sourceById(it.sourceId);
            if (s != null) {
                String auth = authHeader(s);
                if (auth != null) authByUrl.put(it.url, auth);
            }
        }
        if (playContext != null && playContext.startsWith("folder:")) {
            try {
                String rest = playContext.substring("folder:".length());
                int sep = rest.indexOf(':');
                String sid = rest.substring(0, sep), path = rest.substring(sep + 1);
                Source s = sourceById(sid);
                String title = path;
                if (s != null && path.equals(s.url)) title = s.name;
                else {
                    title = lastSegment(path);
                    try { title = URLDecoder.decode(title, "UTF-8"); } catch (Exception ignored) {}
                }
                JSONObject lf = new JSONObject();
                lf.put("sourceId", sid); lf.put("path", path); lf.put("title", title);
                prefs.edit().putString("lastFolder", lf.toString()).apply();
            } catch (Exception ignored) {}
        }
        fullscreen = false;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildPlayerUi();
        ensurePool(playIndex);
        updatePlayerUiForIndex();
        saveResumeSoon();
    }

    // ----- data source: per-URL Basic auth + disk cache -----
    class AuthDataSource implements DataSource {
        DataSource inner;
        final List<TransferListener> listeners = new ArrayList<TransferListener>();
        @Override public void addTransferListener(@NonNull TransferListener l) {
            listeners.add(l);
            if (inner != null) inner.addTransferListener(l);
        }
        @Override public long open(@NonNull DataSpec spec) throws IOException {
            DefaultHttpDataSource.Factory f = new DefaultHttpDataSource.Factory()
                    .setUserAgent("DuanjuPlayer/2.2")
                    .setConnectTimeoutMs(12000)
                    .setReadTimeoutMs(20000)
                    .setAllowCrossProtocolRedirects(true);
            String auth = authByUrl.get(spec.uri.toString());
            if (auth != null) {
                Map<String, String> headers = new HashMap<String, String>();
                headers.put("Authorization", auth);
                f.setDefaultRequestProperties(headers);
            }
            inner = f.createDataSource();
            for (TransferListener l : listeners) inner.addTransferListener(l);
            try {
                return inner.open(spec);
            } catch (IOException e) {
                AppLog.error("DATASOURCE", "open failed uri=" + spec.uri, e);
                throw e;
            }
        }
        @Override public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
            return inner.read(buffer, offset, length);
        }
        @Override public Uri getUri() { return inner == null ? null : inner.getUri(); }
        @Override public Map<String, List<String>> getResponseHeaders() {
            return inner == null ? new HashMap<String, List<String>>() : inner.getResponseHeaders();
        }
        @Override public void close() throws IOException { if (inner != null) inner.close(); }
    }

    DataSource.Factory cachedDataSourceFactory() {
        DataSource.Factory upstream = () -> new AuthDataSource();
        try {
            if (mediaCache == null) {
                File dir = new File(getCacheDir(), "media-cache");
                mediaCache = new SimpleCache(dir,
                        new LeastRecentlyUsedCacheEvictor(500L * 1024 * 1024),
                        new StandaloneDatabaseProvider(this));
            }
        } catch (Exception e) {
            AppLog.error("CACHE", "SimpleCache init failed, playing without cache", e);
            return upstream;
        }
        return new CacheDataSource.Factory()
                .setCache(mediaCache)
                .setUpstreamDataSourceFactory(upstream)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
    }

    ExoPlayer createPlayer(final int idx) {
        Item it = playList.get(idx);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(20000, 90000, 1500, 3000)
                .build();
        ExoPlayer p = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this)
                        .setDataSourceFactory(cachedDataSourceFactory()))
                .setLoadControl(loadControl)
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        MediaItem mi = new MediaItem.Builder()
                .setUri(it.url)
                .setMediaId(String.valueOf(idx))
                .setCustomCacheKey(it.sourceId + "|" + it.url)
                .build();
        p.setMediaItem(mi);
        long[] saved = epPositions.get(idx);
        if (saved != null && saved[0] > 0) p.seekTo(saved[0]);
        p.setPlaybackSpeed(speed);
        p.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (idx != playIndex || loading == null) return;
                if (state == Player.STATE_BUFFERING) loading.setVisibility(View.VISIBLE);
                else if (state == Player.STATE_READY) loading.setVisibility(View.GONE);
                else if (state == Player.STATE_ENDED) onEpisodeEnded();
            }
            @Override public void onPlayerError(@NonNull PlaybackException error) {
                AppLog.error("PLAYER", "error index=" + idx + " code=" + error.errorCode
                        + " name=" + error.getErrorCodeName(), error);
                if (idx != playIndex) return;
                if (loading != null) loading.setVisibility(View.GONE);
                toast("播放失败（格式可能不支持），已跳到下一集");
                if (playIndex < playList.size() - 1) {
                    ui.postDelayed(() -> { if (screen.equals("player")) nextEpisode(1); }, 700);
                }
            }
            @Override public void onVideoSizeChanged(@NonNull VideoSize vs) {
                if (vs.width > 0 && vs.height > 0) {
                    epVideoSize.put(idx, new int[]{vs.width, vs.height});
                    PageHolder h = holders.get(idx);
                    if (h != null) applyTransform(h);
                    if (idx == playIndex) {
                        videoW = vs.width; videoH = vs.height;
                        updateFsButton();
                    }
                }
            }
        });
        p.setPlayWhenReady(idx == playIndex && wantPlay);
        p.prepare();
        PageHolder h = holders.get(idx);
        if (h != null) p.setVideoTextureView(h.texture);
        return p;
    }

    void rememberPosition(int idx) {
        ExoPlayer p = pool.get(idx);
        if (p == null) return;
        long dur = p.getDuration();
        epPositions.put(idx, new long[]{Math.max(0, p.getCurrentPosition()), dur > 0 ? dur : 0});
    }

    void ensurePool(int center) {
        for (int i = center - 1; i <= center + 1; i++) {
            if (i >= 0 && i < playList.size() && !pool.containsKey(i)) {
                try {
                    pool.put(i, createPlayer(i));
                } catch (Exception e) {
                    AppLog.error("PLAYER", "createPlayer failed index=" + i, e);
                    if (i == playIndex) toast("播放器初始化失败，详情见首页日志");
                }
            }
        }
        List<Integer> release = new ArrayList<Integer>();
        for (Integer i : pool.keySet()) if (Math.abs(i - center) > 1) release.add(i);
        for (Integer i : release) {
            rememberPosition(i);
            ExoPlayer p = pool.remove(i);
            PageHolder h = holders.get(i);
            if (h != null) p.clearVideoTextureView(h.texture);
            p.release();
        }
    }

    void onEpisodeEnded() {
        saveResumeClearPos();
        saveFolderMeta();
        if (playIndex < playList.size() - 1) {
            wantPlay = true;
            if (pager != null) pager.setCurrentItem(playIndex + 1, true);
        } else {
            wantPlay = false;
            toast("已播放完最后一集");
            playBtn.setVisibility(View.VISIBLE);
            showControls();
        }
    }

    // ----- pager pages -----
    class PageHolder extends RecyclerView.ViewHolder {
        TextureView texture; int pos = -1;
        PageHolder(FrameLayout frame, TextureView t) { super(frame); texture = t; }
    }

    class PageAdapter extends RecyclerView.Adapter<PageHolder> {
        @NonNull @Override public PageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            FrameLayout frame = new FrameLayout(MainActivity.this);
            frame.setBackgroundColor(Color.BLACK);
            frame.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
            TextView placeholder = tv("", 15, PSUB, false);
            placeholder.setGravity(Gravity.CENTER);
            frame.addView(placeholder, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            frame.setTag(placeholder);
            TextureView texture = new TextureView(MainActivity.this);
            frame.addView(texture, new FrameLayout.LayoutParams(-1, -1));
            PageHolder holder = new PageHolder(frame, texture);
            texture.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> applyTransform(holder));
            return holder;
        }
        @Override public void onBindViewHolder(@NonNull PageHolder h, int position) {
            h.pos = position;
            holders.put(position, h);
            TextView placeholder = (TextView) h.itemView.getTag();
            placeholder.setText("第 " + (position + 1) + " 集\n" + playList.get(position).name);
            ExoPlayer p = pool.get(position);
            if (p != null) p.setVideoTextureView(h.texture);
            applyTransform(h);
        }
        @Override public void onViewRecycled(@NonNull PageHolder h) {
            if (holders.get(h.pos) == h) holders.remove(h.pos);
            ExoPlayer p = pool.get(h.pos);
            if (p != null) p.clearVideoTextureView(h.texture);
            h.pos = -1;
        }
        @Override public int getItemCount() { return playList.size(); }
    }

    void applyTransform(PageHolder h) {
        if (h == null || h.pos < 0) return;
        int[] size = epVideoSize.get(h.pos);
        if (size == null) return;
        int vw = h.texture.getWidth(), vh = h.texture.getHeight();
        if (vw == 0 || vh == 0) { h.texture.post(() -> applyTransform(h)); return; }
        float viewAspect = (float) vw / vh;
        float videoAspect = (float) size[0] / size[1];
        boolean landscapeVideo = size[0] > size[1];
        Matrix m = new Matrix();
        float sx, sy;
        if (fullscreen || landscapeVideo) {
            // fit whole picture (16:9 in portrait letterboxed, fullscreen fills width)
            if (videoAspect > viewAspect) { sx = 1f; sy = viewAspect / videoAspect; }
            else { sx = videoAspect / viewAspect; sy = 1f; }
        } else {
            // vertical drama: fill screen, crop overflow like Hongguo
            if (videoAspect > viewAspect) { sx = videoAspect / viewAspect; sy = 1f; }
            else { sx = 1f; sy = viewAspect / videoAspect; }
        }
        m.setScale(sx, sy, vw / 2f, vh / 2f);
        h.texture.setTransform(m);
    }

    void applyTransformAll() {
        for (PageHolder h : new ArrayList<PageHolder>(holders.values())) applyTransform(h);
    }

    void buildPlayerUi() {
        screen = "player";
        applyWindowTheme();
        root.removeAllViews();
        playerRoot = new FrameLayout(this);
        playerRoot.setBackgroundColor(Color.BLACK);

        pager = new ViewPager2(this);
        pager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        pager.setOffscreenPageLimit(1);
        pager.setAdapter(new PageAdapter());
        final boolean[] userSwiping = new boolean[1];
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageScrollStateChanged(int state) {
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) userSwiping[0] = true;
            }
            @Override public void onPageSelected(int position) {
                boolean byUser = userSwiping[0];
                userSwiping[0] = false;
                onPageChanged(position, byUser);
            }
        });
        playerRoot.addView(pager, new FrameLayout.LayoutParams(-1, -1));

        loading = new ProgressBar(this);
        playerRoot.addView(loading, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER));

        // top bar
        LinearLayout top = row();
        top.setPadding(dp(10), dp(18), dp(14), dp(10));
        Button back = btn("‹", Color.parseColor("#55000000"), WHITE); back.setTextSize(20);
        back.setOnClickListener(v -> {
            // In fullscreen, back first returns to portrait playback;
            // only in portrait does it leave the player.
            if (fullscreen) { toggleFullscreen(); showControls(); }
            else exitPlayer();
        });
        top.addView(back);
        LinearLayout titles = col(); titles.setPadding(dp(10), 0, 0, 0);
        titleTv = tv("", 16, WHITE, true); titleTv.setSingleLine(true); titles.addView(titleTv);
        epTv = tv("", 13, PSUB, false); titles.addView(epTv);
        top.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        topBar = top;
        playerRoot.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        playBtn = tv("▶", 64, Color.parseColor("#CCFFFFFF"), true);
        playBtn.setGravity(Gravity.CENTER); playBtn.setVisibility(View.GONE);
        playerRoot.addView(playBtn, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        gestureTv = tv("", 18, WHITE, true);
        gestureTv.setGravity(Gravity.CENTER);
        gestureTv.setBackground(round(Color.parseColor("#AA000000"), 16));
        gestureTv.setPadding(dp(22), dp(14), dp(22), dp(14));
        gestureTv.setVisibility(View.GONE);
        playerRoot.addView(gestureTv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // bottom controls
        LinearLayout bottom = col();
        bottom.setPadding(dp(16), dp(10), dp(16), dp(22));
        bottom.setBackgroundColor(Color.parseColor("#66000000"));
        LinearLayout timeRow = row();
        timeTv = tv("00:00 / 00:00", 13, WHITE, false);
        timeRow.addView(timeTv, new LinearLayout.LayoutParams(0, -2, 1));
        speedBtn = tv(speedLabel(speed), 14, WHITE, true);
        speedBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        speedBtn.setOnClickListener(v -> showSpeedDialog());
        timeRow.addView(speedBtn);
        TextView eps = tv("选集", 14, WHITE, true);
        eps.setPadding(dp(10), dp(4), dp(10), dp(4));
        eps.setOnClickListener(v -> showEpisodes());
        timeRow.addView(eps);
        swapBtn = tv("☀ 亮度", 14, WHITE, true);
        swapBtn.setPadding(dp(6), dp(4), dp(10), dp(4));
        swapBtn.setOnClickListener(v -> showBrightnessDialog());
        timeRow.addView(swapBtn);
        fsBtn = tv("⛶ 全屏播放", 14, WHITE, true);
        fsBtn.setPadding(dp(10), dp(4), dp(4), dp(4));
        fsBtn.setVisibility(View.GONE);
        fsBtn.setOnClickListener(v -> { toggleFullscreen(); showControls(); });
        timeRow.addView(fsBtn);
        bottom.addView(timeRow);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                ExoPlayer cp = currentPlayer();
                if (fromUser && cp != null && cp.getDuration() > 0) {
                    long dur = cp.getDuration();
                    timeTv.setText(fmtTime((int) (dur * p / 1000)) + " / " + fmtTime((int) dur));
                }
            }
            public void onStartTrackingTouch(SeekBar sb) { seeking = true; cancelHideControls(); }
            public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                ExoPlayer cp = currentPlayer();
                if (cp != null && cp.getDuration() > 0) cp.seekTo(cp.getDuration() * sb.getProgress() / 1000);
                showControls();
            }
        });
        bottom.addView(seek);
        TextView hint = tv("上滑下一集 · 下滑上一集 · 点按暂停/播放 · 下半屏左右滑动调进度", 12, PSUB, false);
        hint.setGravity(Gravity.CENTER);
        bottom.addView(hint);
        controls = bottom;
        playerRoot.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // Mini progress bar pinned to the bottom edge, only while scrubbing
        // with the lower-half horizontal swipe (controls stay hidden).
        miniBar = new FrameLayout(this);
        miniBar.setBackgroundColor(Color.parseColor("#55FFFFFF"));
        miniFill = new View(this);
        miniFill.setBackgroundColor(ACCENT);
        miniBar.addView(miniFill, new FrameLayout.LayoutParams(0, -1, Gravity.LEFT));
        miniBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams miniLp = new FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM);
        playerRoot.addView(miniBar, miniLp);

        root.addView(playerRoot, new FrameLayout.LayoutParams(-1, -1));
        showControls();
        startTicker();
        // Must be last: setCurrentItem synchronously fires onPageSelected,
        // whose handler touches titleTv/loading/controls. (v2.0 crash when
        // entering at index > 0, e.g. 继续观看第8集: titleTv was still null.)
        if (playIndex > 0) pager.setCurrentItem(playIndex, false);
    }

    void onPageChanged(int position, boolean byUser) {
        AppLog.log("PLAYER", "page=" + position + " byUser=" + byUser);
        if (position == playIndex && pool.containsKey(position)) {
            // initial selection callback; still refresh UI below
        }
        rememberPosition(playIndex);
        playIndex = position;
        ensurePool(position);
        for (Map.Entry<Integer, ExoPlayer> e : pool.entrySet()) {
            if (e.getKey() != position) e.getValue().setPlayWhenReady(false);
        }
        ExoPlayer cp = currentPlayer();
        if (cp != null) {
            if (cp.getPlaybackState() == Player.STATE_ENDED) cp.seekTo(0);
            cp.setPlayWhenReady(wantPlay);
        }
        updatePlayerUiForIndex();
        if (byUser) showControls();
        saveResumeSoon();
        saveFolderMeta();
    }

    void updatePlayerUiForIndex() {
        if (playIndex < 0 || playIndex >= playList.size() || titleTv == null) return;
        Item it = playList.get(playIndex);
        titleTv.setText(it.name);
        epTv.setText("第 " + (playIndex + 1) + " / " + playList.size() + " 集");
        int[] size = epVideoSize.get(playIndex);
        if (size != null) { videoW = size[0]; videoH = size[1]; }
        else { videoW = 0; videoH = 0; }
        updateFsButton();
        ExoPlayer cp = currentPlayer();
        boolean buffering = cp != null && cp.getPlaybackState() == Player.STATE_BUFFERING;
        if (loading != null) loading.setVisibility(buffering ? View.VISIBLE : View.GONE);
        if (playBtn != null) playBtn.setVisibility(
                (!wantPlay && controlsVisible) ? View.VISIBLE : View.GONE);
    }

    /** Cache a frame of the current episode for the home 继续观看 card. */
    void captureThumb() {
        try {
            if (playIndex < 0 || playIndex >= playList.size()) return;
            PageHolder h = holders.get(playIndex);
            if (h == null || h.texture == null || !h.texture.isAvailable()) return;
            Bitmap bmp = h.texture.getBitmap(720, 405);
            if (bmp == null) return;
            String url = playList.get(playIndex).url;
            io.execute(() -> {
                try {
                    File f = new File(getFilesDir(), "resume_thumb.jpg");
                    FileOutputStream out = new FileOutputStream(f);
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, out);
                    out.close();
                    prefs.edit().putString("resumeThumbUrl", url).apply();
                } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
    }

    /**
     * Outline color for white text over a screenshot: follows the frame's
     * dominant hue (saturation-weighted hue histogram), darkened enough
     * that white fill stays readable on any background. Near-grayscale
     * frames get a dark neutral derived from their average luminance.
     */
    int strokeColorFor(Bitmap src) {
        try {
            int w = 64;
            int h = Math.max(1, src.getHeight() * w / Math.max(1, src.getWidth()));
            Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
            double[] bins = new double[36];
            double satSum = 0, lumSum = 0;
            int total = 0, colorful = 0;
            float[] hsv = new float[3];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int px = small.getPixel(x, y);
                    lumSum += (0.299 * Color.red(px) + 0.587 * Color.green(px)
                            + 0.114 * Color.blue(px)) / 255.0;
                    total++;
                    Color.colorToHSV(px, hsv);
                    if (hsv[1] > 0.25f && hsv[2] > 0.15f) {
                        bins[(int) (hsv[0] / 10) % 36] += hsv[1];
                        satSum += hsv[1];
                        colorful++;
                    }
                }
            }
            double lum = total > 0 ? lumSum / total : 0.5;
            float v = lum > 0.6 ? 0.20f : lum > 0.35 ? 0.26f : 0.34f;
            if (colorful < total * 0.08) {
                int g = Math.round(255 * v);
                return Color.rgb(g, g, Math.min(255, g + 6));
            }
            int best = 0;
            double bestW = -1;
            for (int i = 0; i < 36; i++) {
                double weight = bins[i] + 0.5 * (bins[(i + 35) % 36] + bins[(i + 1) % 36]);
                if (weight > bestW) { bestW = weight; best = i; }
            }
            float hue = best * 10 + 5;
            float sat = (float) Math.max(0.45, Math.min(0.85, satSum / colorful * 1.1));
            return Color.HSVToColor(new float[]{hue, sat, v});
        } catch (Exception e) {
            return Color.parseColor("#2A2A30");
        }
    }

    Bitmap scaleDown(Bitmap src, int maxW) {
        if (src.getWidth() <= maxW) return src;
        int h = Math.max(1, src.getHeight() * maxW / src.getWidth());
        return Bitmap.createScaledBitmap(src, maxW, h, true);
    }

    /** Async: cached frame if it matches, else retriever frame from remote.
     *  Shows the frame sharp (no blur/shade) and outlines card text in a
     *  darkened version of the frame's dominant color. */
    void loadResumeThumb(ImageView iv, Item it, int posMs, StrokeTextView... texts) {
        io.execute(() -> {
            Bitmap bmp = null;
            try {
                File f = new File(getFilesDir(), "resume_thumb.jpg");
                if (f.exists() && it.url.equals(prefs.getString("resumeThumbUrl", ""))) {
                    bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                }
                if (bmp == null) {
                    MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                    Source s = sourceById(it.sourceId);
                    Map<String, String> headers = new HashMap<String, String>();
                    if (s != null) {
                        String auth = authHeader(s);
                        if (auth != null) headers.put("Authorization", auth);
                    }
                    mmr.setDataSource(it.url, headers);
                    bmp = mmr.getFrameAtTime(Math.max(0, posMs) * 1000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    mmr.release();
                    if (bmp != null) {
                        bmp = scaleDown(bmp, 960);
                        FileOutputStream out = new FileOutputStream(f);
                        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out);
                        out.close();
                        prefs.edit().putString("resumeThumbUrl", it.url).apply();
                    }
                }
            } catch (Exception e) {
                AppLog.error("THUMB", "load failed", e);
            }
            if (bmp != null) {
                final Bitmap sharp = bmp;
                final int stroke = strokeColorFor(bmp);
                ui.post(() -> {
                    if (!screen.equals("home")) return;
                    iv.setImageBitmap(sharp);
                    for (StrokeTextView t : texts) {
                        t.setTextColor(WHITE);
                        t.setStroke(stroke, Math.max(3f,
                                1.3f * getResources().getDisplayMetrics().density));
                    }
                });
            }
        });
    }

    void saveResumeClearPos() {
        try {
            JSONObject o = new JSONObject(prefs.getString("resume", "{}"));
            o.put("pos", 0);
            prefs.edit().putString("resume", o.toString()).apply();
        } catch (Exception ignored) {}
    }

    void saveResumeSoon() {
        ui.postDelayed(() -> saveResume(), 800);
    }

    void nextEpisode(int delta) {
        int n = playIndex + delta;
        if (n < 0) { toast("已经是第一集"); return; }
        if (n >= playList.size()) { toast("已经是最后一集"); return; }
        saveResume();
        wantPlay = true;
        if (pager != null) pager.setCurrentItem(n, true);
    }

    void togglePlay() {
        ExoPlayer cp = currentPlayer();
        if (cp == null) return;
        if (wantPlay) {
            wantPlay = false;
            cp.pause();
            playBtn.setVisibility(View.VISIBLE);
            showControls();
            saveResume();
            saveFolderMeta();
            captureThumb();
        } else {
            wantPlay = true;
            if (cp.getPlaybackState() == Player.STATE_ENDED) cp.seekTo(0);
            cp.play();
            playBtn.setVisibility(View.GONE);
            hideControls();
        }
    }

    // ----- gestures: tap = pause/play, lower-half horizontal swipe = scrub.
    // Vertical swipes are left to ViewPager2. -----
    float gDownX, gDownY; long gDownT;
    int gMode; // 0 undecided, 1 scrubbing
    long gSeekStart, gSeekTarget, gLastPreviewAt;
    int gLastPreview;

    boolean touchOnControls(float y) {
        if (!controlsVisible) return false;
        if (topBar != null && y < topBar.getBottom()) return true;
        if (controls != null && y > controls.getTop()) return true;
        return false;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!screen.equals("player") || pager == null) return super.dispatchTouchEvent(ev);
        int w = playerRoot.getWidth(), h = playerRoot.getHeight();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gDownX = ev.getX(); gDownY = ev.getY();
                gDownT = System.currentTimeMillis(); gMode = 0;
                return super.dispatchTouchEvent(ev);
            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getX() - gDownX, dy = ev.getY() - gDownY;
                ExoPlayer cp = currentPlayer();
                if (gMode == 0 && gDownY > h / 2f && !touchOnControls(gDownY)
                        && Math.abs(dx) > dp(28) && Math.abs(dx) > Math.abs(dy) * 1.4f
                        && cp != null && cp.getDuration() > 0) {
                    gMode = 1; gLastPreview = -1;
                    gSeekStart = Math.max(0, cp.getCurrentPosition());
                    hideControls();
                    MotionEvent cancel = MotionEvent.obtain(gDownT, System.currentTimeMillis(),
                            MotionEvent.ACTION_CANCEL, ev.getX(), ev.getY(), 0);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
                if (gMode == 1 && cp != null && w > 0) {
                    long dur = cp.getDuration();
                    if (dur > 0) {
                        long deltaMs = (long) (dx / w * 120000); // full width = 120s
                        gSeekTarget = Math.max(0, Math.min(dur, gSeekStart + deltaMs));
                        long diff = (gSeekTarget - gSeekStart) / 1000;
                        gestureTv.setText((diff >= 0 ? "⏩ +" : "⏪ ") + diff + "秒   "
                                + fmtTime((int) gSeekTarget) + " / " + fmtTime((int) dur));
                        gestureTv.setVisibility(View.VISIBLE);
                        updateMiniBar(gSeekTarget, dur);
                        long now = System.currentTimeMillis();
                        if (Math.abs(gSeekTarget - gLastPreview) > 800 && now - gLastPreviewAt > 120) {
                            gLastPreview = (int) gSeekTarget;
                            gLastPreviewAt = now;
                            cp.seekTo(gSeekTarget); // picture follows scrub position
                        }
                    }
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }
            case MotionEvent.ACTION_UP: {
                if (gMode == 1) {
                    ExoPlayer cp = currentPlayer();
                    if (cp != null) cp.seekTo(gSeekTarget);
                    ui.postDelayed(() -> {
                        if (gestureTv != null) gestureTv.setVisibility(View.GONE);
                        if (miniBar != null) miniBar.setVisibility(View.GONE);
                    }, 400);
                    gMode = 0;
                    return true;
                }
                float dy = ev.getY() - gDownY, dx = ev.getX() - gDownX;
                long dt = System.currentTimeMillis() - gDownT;
                if (dt < 400 && Math.abs(dy) < dp(24) && Math.abs(dx) < dp(24)
                        && !touchOnControls(gDownY)) {
                    togglePlay();
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }
            default:
                return super.dispatchTouchEvent(ev);
        }
    }

    void updateMiniBar(long pos, long dur) {
        if (miniBar == null || miniFill == null || dur <= 0) return;
        miniBar.setVisibility(View.VISIBLE);
        int w = miniBar.getWidth();
        if (w == 0) w = playerRoot != null ? playerRoot.getWidth() : 0;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) miniFill.getLayoutParams();
        lp.width = (int) (w * Math.max(0, Math.min(1.0, (double) pos / dur)));
        miniFill.setLayoutParams(lp);
    }

    void showControls() {
        controlsVisible = true;
        if (controls != null) controls.setVisibility(View.VISIBLE);
        if (topBar != null) topBar.setVisibility(View.VISIBLE);
        // Paused-state triangle follows the controls: shown with them,
        // hidden together after 3s.
        if (playBtn != null) playBtn.setVisibility(wantPlay ? View.GONE : View.VISIBLE);
        cancelHideControls();
        hideControlsRun = () -> hideControls();
        ui.postDelayed(hideControlsRun, 3000);
    }

    void cancelHideControls() {
        if (hideControlsRun != null) ui.removeCallbacks(hideControlsRun);
    }

    void hideControls() {
        controlsVisible = false;
        cancelHideControls();
        if (controls != null) controls.setVisibility(View.GONE);
        if (topBar != null) topBar.setVisibility(View.GONE);
        if (playBtn != null) playBtn.setVisibility(View.GONE);
    }

    void showBrightnessDialog() {
        cancelHideControls();
        LinearLayout box = col();
        box.setPadding(dp(22), dp(16), dp(22), dp(8));
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        float cur = lp.screenBrightness < 0 ? 0.5f : lp.screenBrightness;
        TextView label = tv("亮度 " + Math.round(cur * 100) + "%", 15, TEXT, false);
        box.addView(label);
        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(Math.round(cur * 100));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int prog, boolean fromUser) {
                float val = Math.max(0.01f, prog / 100f);
                WindowManager.LayoutParams wlp = getWindow().getAttributes();
                wlp.screenBrightness = val;
                getWindow().setAttributes(wlp);
                label.setText("亮度 " + prog + "%");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        // Explicit MATCH_PARENT so the slider can never overflow the
        // dialog content panel on narrow screens.
        box.addView(sb, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        dialogBuilder().setTitle("屏幕亮度").setView(box)
                .setPositiveButton("完成", (d, w) -> showControls())
                .setOnCancelListener(d -> showControls())
                .show();
    }

    String speedLabel(float s) {
        return (s == Math.floor(s) ? String.format(Locale.US, "%.1f", s)
                : String.valueOf(s)) + "x";
    }

    void showSpeedDialog() {
        cancelHideControls();
        final float[] speeds = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f};
        String[] labels = new String[speeds.length];
        int checked = 1;
        for (int i = 0; i < speeds.length; i++) {
            labels[i] = speedLabel(speeds[i]) + (speeds[i] == 1.0f ? "（默认）" : "");
            if (speeds[i] == speed) checked = i;
        }
        dialogBuilder().setTitle("播放倍速")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    speed = speeds[which];
                    if (speedBtn != null) speedBtn.setText(speedLabel(speed));
                    for (ExoPlayer p : pool.values()) p.setPlaybackSpeed(speed);
                    AppLog.log("PLAYER", "speed=" + speed);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .setOnDismissListener(d -> showControls())
                .show();
    }

    boolean isLandscapeVideo() { return videoW > 0 && videoH > 0 && videoW > videoH; }

    void updateFsButton() {
        if (fsBtn != null) fsBtn.setVisibility(isLandscapeVideo() ? View.VISIBLE : View.GONE);
    }

    void toggleFullscreen() {
        fullscreen = !fullscreen;
        AppLog.log("PLAYER", "fullscreen=" + fullscreen);
        if (fullscreen) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            fsBtn.setText("退出全屏");
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            fsBtn.setText("⛶ 全屏播放");
        }
        ui.postDelayed(() -> { applyTransformAll(); updateFsButton(); }, 350);
    }

    void showEpisodes() {
        cancelHideControls();
        // Weight-based rows, no pixel estimation: the dialog theme caps
        // the actual window width below the requested 92% of screen and
        // adds its own content-panel padding, so any precomputed fixed
        // button width can overflow and clip the last column (v2.3/v2.4
        // bug). Each row is a horizontal LinearLayout whose buttons use
        // layout_weight=1 with width 0, so they always split whatever
        // width the dialog really gives us.
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int cols = dm.widthPixels > dm.heightPixels ? 8 : 5;
        ScrollView sv = new ScrollView(this);
        LinearLayout box = col();
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        AlertDialog dlg = dialogBuilder().setTitle("选集（共 " + playList.size() + " 集）")
                .setView(sv).setNegativeButton("关闭", (d, w) -> showControls())
                .setOnCancelListener(d -> showControls())
                .create();
        for (int r = 0; r * cols < playList.size(); r++) {
            LinearLayout rowL = row();
            rowL.setWeightSum(cols);
            for (int c = 0; c < cols; c++) {
                int i = r * cols + c;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, dp(48), 1f);
                lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                if (i >= playList.size()) {
                    // spacer keeps last-row buttons the same width
                    View sp = new View(this);
                    sp.setLayoutParams(lp);
                    rowL.addView(sp);
                    continue;
                }
                final int idx = i;
                Button b = btn(String.valueOf(i + 1),
                        i == playIndex ? ACCENT : CARD2, TEXT);
                b.setPadding(0, 0, 0, 0);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setMinHeight(0);
                b.setMinimumHeight(0);
                b.setGravity(Gravity.CENTER);
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> {
                    dlg.dismiss();
                    if (idx != playIndex) {
                        saveResume();
                        wantPlay = true;
                        pager.setCurrentItem(idx, Math.abs(idx - playIndex) <= 2);
                    }
                    showControls();
                });
                rowL.addView(b);
            }
            box.addView(rowL, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        sv.addView(box, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        dlg.show();
    }

    void startTicker() {
        stopTicker();
        ticker = new Runnable() {
            public void run() {
                ExoPlayer cp = currentPlayer();
                if (cp != null && seek != null) {
                    long pos = Math.max(0, cp.getCurrentPosition());
                    long dur = cp.getDuration();
                    if (!seeking && dur > 0) {
                        seek.setProgress((int) (pos * 1000 / dur));
                        timeTv.setText(fmtTime((int) pos) + " / " + fmtTime((int) dur));
                    }
                    if (System.currentTimeMillis() - lastSave > 3000 && cp.isPlaying()) {
                        lastSave = System.currentTimeMillis();
                        saveResume();
                    }
                    if (System.currentTimeMillis() - lastMetaWrite > 15000 && cp.isPlaying()) {
                        saveFolderMeta();
                    }
                }
                ui.postDelayed(this, 500);
            }
        };
        ui.post(ticker);
    }

    void stopTicker() { if (ticker != null) ui.removeCallbacks(ticker); }

    void exitPlayer() {
        saveResume();
        saveFolderMeta();
        captureThumb();
        stopPlayer();
        showHome();
    }

    void stopPlayer() {
        stopTicker();
        cancelHideControls();
        for (ExoPlayer p : pool.values()) p.release();
        pool.clear();
        holders.clear();
        pager = null;
        playerRoot = null;
    }

    @Override public void onBackPressed() {
        if (screen.equals("player")) {
            if (fullscreen) { toggleFullscreen(); return; }
            exitPlayer();
        } else if (screen.equals("browse")) {
            browseBack();
        } else if (screen.equals("log")) {
            showHome();
        } else if (screen.equals("edit")) {
            saveData(); showHome();
        } else super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        if (screen.equals("player")) {
            saveResume();
            saveFolderMeta();
            captureThumb();
            ExoPlayer cp = currentPlayer();
            if (cp != null && cp.isPlaying()) {
                cp.pause();
                wantPlay = false;
                if (playBtn != null && controlsVisible) playBtn.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override protected void onDestroy() {
        stopPlayer();
        io.shutdownNow();
        super.onDestroy();
    }
}
