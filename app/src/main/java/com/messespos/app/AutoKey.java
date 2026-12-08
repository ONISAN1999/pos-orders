package com.messespos.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.messespos.app.UI.*;

/** คีย์ออเดอร์เข้า Wongnai POS อัตโนมัติ ด้วยการ "จำตำแหน่ง" บนหน้าจอ
 *  - ตารางเมนู: จำกรอบ (ช่องแรก + ระยะห่าง) แล้วผูกชื่อเมนูกับช่อง
 *  - ป๊อปอัปตัวเลือก: จำปุ่ม + / เพิ่ม / ตัวเลือกแถว 1-3
 *  - ขั้นตอนเริ่มบิล/จบบิล: จำเป็นลำดับจุดแตะ
 *  ตำแหน่งเก็บแยกตามขนาดจอ (กว้างxสูง@dpi) */
public class AutoKey {

    public interface Host {
        void bubbles(boolean show);      // ซ่อน/แสดงฟองลอยทั้งหมด
        void done();                     // สอนเสร็จ/ยกเลิก → กลับหน้าตั้งค่า
        List<String> orderNames();       // ชื่อเมนูที่เคยเห็นในออเดอร์
    }

    private static final int PURPLE = 0xFF7C3AED, ORANGE = 0xFFF05A28, GREEN = 0xFF139A4B, RED = 0xFFEF4444, DARK = 0xFF1F2430;
    private static final String WEB_URL = Cloud.DEFAULT_URL + "/pub/bangfan/menu.json";

    private final Context c;
    private final WindowManager wm;
    private final Handler ui;
    private final int wtype;
    private final Host host;

    public AutoKey(Context c, WindowManager wm, Handler ui, int wtype, Host host) {
        this.c = c; this.wm = wm; this.ui = ui; this.wtype = wtype; this.host = host;
    }

    /* ======================= ข้อมูล ======================= */

    public String screenKey() {
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return m.widthPixels + "x" + m.heightPixels + "@" + m.densityDpi;
    }

    private JSONObject data; private String dataKey = "";
    private JSONObject d() {
        String k = screenKey();
        if (data == null || !k.equals(dataKey)) {
            try { data = new JSONObject(Cloud.prefs(c).getString("ak_" + k, "{}")); } catch (Exception e) { data = new JSONObject(); }
            dataKey = k;
        }
        return data;
    }
    private void save() { Cloud.prefs(c).edit().putString("ak_" + dataKey, d().toString()).apply(); }

    public void clearAll() { Cloud.prefs(c).edit().remove("ak_" + screenKey()).apply(); data = null; }

    private static String norm(String s) { return s == null ? "" : s.trim().replaceAll("\\s+", " "); }

    public boolean hasGrid() { return d().optJSONObject("grid") != null; }
    public boolean hasPop() { return d().optJSONObject("pop") != null; }
    public boolean hasShip() { return d().optJSONObject("ship") != null; }
    private JSONArray pages() {
        JSONArray a = d().optJSONArray("pages");
        if (a == null) { a = new JSONArray(); try { d().put("pages", a); } catch (Exception ignored) {} }
        return a;
    }
    public int pageCount() { return pages().length(); }
    public int seqCount(String key) { JSONArray a = d().optJSONArray(key); return a == null ? 0 : a.length(); }

    private float[] cellCenter(int idx) {
        JSONObject g = d().optJSONObject("grid");
        if (g == null) return null;
        int cols = Math.max(1, g.optInt("cols", 5));
        return new float[]{ (float) (g.optDouble("x0") + (idx % cols) * g.optDouble("dx")), (float) (g.optDouble("y0") + (idx / cols) * g.optDouble("dy")) };
    }

    /** ชื่อแบบย่อไว้เทียบ: ตัดวงเล็บเหลี่ยม ช่องว่าง และคำว่า ไซต์/ไซส์ ออก (ชื่อใน Messes กับใน Owner สะกดไม่เหมือนกัน) */
    private static String key(String s) {
        return norm(s).toLowerCase().replace("[", "").replace("]", "").replace("ไซต์", "").replace("ไซส์", "").replaceAll("\\s+", "");
    }

    /** ชื่อแบบย่อ โดยตัด "ป้ายในวงเล็บเหลี่ยม" ทิ้งทั้งก้อน เช่น "[ แกะ S ] ข้าวหน้ากุ้งแกะไซต์ S" → "ข้าวหน้ากุ้งแกะs" */
    private static String keyNoTag(String s) { return key(norm(s).replaceAll("\\[[^\\]]*\\]", " ")); }

    private String lastBound = "";   // ชื่อเมนู (ตามที่ผูกไว้) ของผลการค้นล่าสุด

    /** หาเมนูในหมวดที่สอนไว้ → {หมวด, ช่อง} หรือ null
     *  ลำดับ: ตรงตัว → ตรงแบบย่อ → ตรงเมื่อตัดป้าย [..] ออก (ต้องเจอเมนูเดียว ไม่เดาจากคำที่ซ้อนกัน) */
    /** ชื่อเมนูใน Messes ที่เรียกต่างจากใน Wongnai POS (ชื่อย่อ → ชื่อใน POS) */
    private static final Map<String, String> ALIAS = new HashMap<>();
    static {
        ALIAS.put(key("ข้าว 1 ถุง"), "ข้าวเปล่า");
        ALIAS.put(key("โค้กแก้วโอ่ง"), "โค้กโอ่ง");
    }

    private int[] find(String name) {
        int[] r = find0(name);
        if (r == null) { String a = ALIAS.get(key(name)); if (a != null) r = find0(a); }
        return r;
    }

    /** ชื่อนี้ซ้ำกับเมนูบนเว็บ/ชื่อเทียบเท่าอยู่แล้วไหม (ไม่ต้องถามให้ผูกซ้ำ) */
    private boolean knownName(String name) {
        String k = key(name), kt = keyNoTag(name);
        if (ALIAS.containsKey(k)) return true;
        for (String w : webNames) {
            String kk = key(w), kkt = keyNoTag(w);
            if (kk.equals(k) || (k.length() >= 4 && !kkt.isEmpty() && (kkt.equals(k) || kk.equals(kt)))) return true;
        }
        return false;
    }

    private int[] find0(String name) {
        String n = norm(name), k = key(name), kt = keyNoTag(name);
        JSONArray ps = pages();
        int[] exact = null, loose = null; String exactN = "", looseN = ""; int looseCount = 0;
        for (int i = 0; i < ps.length(); i++) {
            JSONObject cells = ps.optJSONObject(i) == null ? null : ps.optJSONObject(i).optJSONObject("cells");
            if (cells == null) continue;
            java.util.Iterator<String> it = cells.keys();
            while (it.hasNext()) {
                String ck = it.next(); String cn = norm(cells.optString(ck)); int ci;
                try { ci = Integer.parseInt(ck); } catch (Exception e) { continue; }
                if (cn.equals(n)) { lastBound = cn; return new int[]{ i, ci }; }
                String kk = key(cn), kkt = keyNoTag(cn);
                if (k.isEmpty() || kk.isEmpty()) continue;
                if (kk.equals(k)) { if (exact == null) { exact = new int[]{ i, ci }; exactN = cn; } continue; }
                if (k.length() >= 4 && !kkt.isEmpty() && (kkt.equals(k) || kk.equals(kt) || (!kt.isEmpty() && kkt.equals(kt)))) {
                    looseCount++; loose = new int[]{ i, ci }; looseN = cn;
                }
            }
        }
        if (exact != null) { lastBound = exactN; return exact; }
        if (loose != null && looseCount == 1) { lastBound = looseN; return loose; }
        return null;
    }

    /* ---------- เมนูบนเว็บ (ชื่อ / หมวด / ตัวเลือก) ---------- */
    private List<String> webNames = new ArrayList<>();
    private List<String> webCats = new ArrayList<>();   // ชื่อหมวดบนเว็บ ตามลำดับ
    private Map<String, String> webCat = new HashMap<>();
    private Map<String, List<String>> webOpts = new HashMap<>();
    private boolean webParsed = false;

    private void parseWeb() {
        webNames = new ArrayList<>(); webCat = new HashMap<>(); webOpts = new HashMap<>(); webCats = new ArrayList<>();
        try {
            JSONObject m = new JSONObject(Cloud.prefs(c).getString("ak_webmenu", "{}"));
            JSONArray cats = m.optJSONArray("cats");
            if (cats != null) for (int i = 0; i < cats.length(); i++) {
                JSONObject cat = cats.optJSONObject(i); if (cat == null) continue;
                JSONArray its = cat.optJSONArray("items"); if (its == null) continue;
                for (int j = 0; j < its.length(); j++) {
                    JSONObject it = its.optJSONObject(j); if (it == null) continue;
                    String n = norm(it.optString("name")); if (n.isEmpty()) continue;
                    webNames.add(n); webCat.put(n, cat.optString("name"));
                    if (!webCats.contains(cat.optString("name"))) webCats.add(cat.optString("name"));
                    JSONArray os = it.optJSONArray("opts");
                    if (os != null && os.length() > 0) {
                        List<String> l = new ArrayList<>();
                        for (int k = 0; k < os.length(); k++) { JSONObject o = os.optJSONObject(k); if (o != null) l.add(norm(o.optString("name"))); }
                        webOpts.put(n, l);
                    }
                }
            }
        } catch (Exception ignored) {}
        webParsed = true;
    }
    private void web() { if (!webParsed) parseWeb(); }

    /** ดึงเมนูจากหน้าเว็บสั่งอาหาร (พื้นหลัง) */
    public void refreshWeb(final Runnable after) {
        new Thread(() -> {
            try {
                java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(WEB_URL).openConnection();
                con.setConnectTimeout(8000); con.setReadTimeout(10000);
                if (con.getResponseCode() == 200) {
                    java.io.InputStream in = con.getInputStream();
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(); byte[] buf = new byte[4096]; int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                    in.close();
                    String body = new String(bos.toByteArray(), "UTF-8");
                    if (body.trim().startsWith("{")) { Cloud.prefs(c).edit().putString("ak_webmenu", body).apply(); webParsed = false; }
                }
                con.disconnect();
            } catch (Exception ignored) {}
            if (after != null) ui.post(after);
        }).start();
    }

    /** ตำแหน่งแถวของตัวเลือกในป๊อปอัป (0-2) หรือ -1 */
    private int optRow(String menu, String opt) {
        web();
        List<String> l = webOpts.get(norm(menu));
        if (l != null) { int i = l.indexOf(norm(opt)); if (i >= 0) return i; }
        for (List<String> x : webOpts.values()) { int i = x.indexOf(norm(opt)); if (i >= 0) return i; }
        return -1;
    }
    private List<String> allOptNames() {
        web();
        List<String> out = new ArrayList<>();
        for (List<String> x : webOpts.values()) for (String s : x) if (!out.contains(s)) out.add(s);
        return out;
    }
    private boolean hasPopup(String menu) {
        JSONObject p = d().optJSONObject("popup");
        String n = norm(menu);
        if (p != null && p.has(n)) return p.optBoolean(n);
        web();
        return webOpts.containsKey(n);
    }

    /* ---------- แยกบรรทัดออเดอร์ ---------- */
    public static class Item { public String name = ""; public int qty = 1; public String note = ""; }
    private static final java.util.regex.Pattern LINE = java.util.regex.Pattern.compile("^(.*?)(?:\\s+[xX×]\\s*(\\d+))?\\s+(\\d[\\d,]*)\\s*บาท(?:\\s*\\((.*)\\))?\\s*$");

    public static List<Item> parse(List<String> lines) {
        List<Item> out = new ArrayList<>();
        for (String line : lines) {
            String t = line == null ? "" : line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("ช่องทางชำระ") || t.startsWith("สถานะ") || t.startsWith("ยอดรวม") || t.startsWith("หมายเหตุ")) continue;
            if (t.startsWith("นัดส่ง") || t.startsWith("นัดรับ") || t.startsWith("มัดจำ") || t.startsWith("รหัสลูกค้า")) continue;
            if (t.startsWith("ค่าส่ง") || t.startsWith("ส่งฟรี")) continue;
            Item it = new Item();
            java.util.regex.Matcher m = LINE.matcher(t);
            if (m.find()) {
                it.name = norm(m.group(1));
                if (m.group(2) != null) { try { it.qty = Math.max(1, Integer.parseInt(m.group(2))); } catch (Exception ignored) {} }
                if (m.group(4) != null) it.note = m.group(4);
            } else it.name = norm(t);
            if (!it.name.isEmpty()) out.add(it);
        }
        return out;
    }

    /* ======================= หน้าต่างสอน ======================= */

    private static final int M_GRID = 1, M_PAGE = 2, M_POP = 3, M_SEQ = 4, M_SHIP = 5;
    private static final String[] SHIP_LABELS = { "แท็บหมวด \"ค่าส่ง\"", "ช่องเมนู \"ค่าส่ง\" (แป้นราคาจะเด้งขึ้น)", "ปุ่มเลข 7", "ปุ่มเลข 9", "ปุ่มเลข 1", "ปุ่ม \"ตกลง\"", "รายการ \"ค่าส่ง\" ในบิลด้านขวา", "ช่อง \"เพิ่มโน้ต\" (ที่จะใส่ที่อยู่ลูกค้า)", "ปุ่ม \"แก้ไข\"" };
    private static final boolean[] SHIP_FWD = { true, true, false, false, false, true, true, false, true };
    private static final String[] SHIP_KEYS = { "tab", "tile", "k7", "k9", "k1", "ok", "line", "note", "edit" };
    private static final String[] POP_LABELS = { "ปุ่ม + (เพิ่มจำนวน)", "ปุ่ม \"เพิ่ม\" สีส้ม", "ตัวเลือกแถวที่ 1", "ตัวเลือกแถวที่ 2 (ถ้ามี)", "ตัวเลือกแถวที่ 3 (ถ้ามี)" };

    private View pill;                 // แถบเล็ก: เตรียมหน้าจอ / กำลังคีย์ / สรุป
    private FrameLayout ov;            // ชั้นโปร่งใสเต็มจอ (รับการแตะ)
    private DrawView draw;
    private LinearLayout bar;
    private WindowManager.LayoutParams ovParams;
    private int veilA = 60;            // ความทึบของชั้นสอน 0-200
    private boolean barTop = false;

    private int mode;
    private final List<float[]> pts = new ArrayList<>();
    private int cols = 5, rows = 4;
    private float gx0, gy0, gdx, gdy;   // กรอบตารางที่กำลังปรับ (ช่องแรก + ระยะห่าง)
    private boolean gridSet = false;
    private String seqKey = "", seqTitle = "";
    // สอนหมวด
    private int pageIdx = -1;
    private float[] tabPt;
    private List<String> cand = new ArrayList<>();
    private int candI = 0;
    private final LinkedHashMap<Integer, String> binds = new LinkedHashMap<>();
    private final List<Integer> bindOrder = new ArrayList<>();
    private final Map<String, Boolean> popFlag = new HashMap<>();

    public boolean busy() { return ov != null || pill != null; }

    private void removePill() { if (pill != null) { try { wm.removeView(pill); } catch (Exception ignored) {} pill = null; } }
    private void removeOv() { if (ov != null) { try { wm.removeView(ov); } catch (Exception ignored) {} ov = null; draw = null; bar = null; } }

    private TextView pbtn(String s, int bg) {
        TextView t = text(c, s, 13, true, WHITE);
        t.setGravity(Gravity.CENTER); t.setSingleLine(true);
        t.setPadding(dp(c, 13), dp(c, 9), dp(c, 13), dp(c, 9));
        t.setBackground(glass(c, bg, 10, 0));
        LinearLayout.LayoutParams l = lp(WRAP, WRAP); l.leftMargin = dp(c, 7);
        t.setLayoutParams(l);
        return t;
    }

    private void showPill(LinearLayout content) {
        removePill();
        content.setBackground(glass(c, DARK, 14, 0));
        content.setPadding(dp(c, 14), dp(c, 9), dp(c, 10), dp(c, 9));
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setElevation(dp(c, 16));
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WRAP, WRAP, wtype,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(c, 6);
        pill = content;
        try { wm.addView(content, p); } catch (Exception e) { pill = null; }
    }

    /** ขั้นเตรียม: ให้ผู้ใช้จัดหน้าจอ Wongnai POS ให้พร้อมก่อน แล้วกด ▶ เริ่ม */
    private void arm(String hint, final Runnable start) {
        host.bubbles(false);
        LinearLayout r = row(c);
        TextView t = text(c, "🎯 " + hint, 13, true, WHITE);
        t.setMaxWidth(dp(c, 460));
        r.addView(t);
        TextView go = pbtn("▶ เริ่มสอน", ORANGE);
        Fx.onTap(go, () -> { removePill(); start.run(); });
        r.addView(go);
        TextView x = pbtn("✕", 0xFF3A4150);
        Fx.onTap(x, () -> { removePill(); host.bubbles(true); host.done(); });
        r.addView(x);
        showPill(r);
    }

    public void teachGrid() {
        arm("เปิดหน้า \"สั่งและชำระเงิน\" ของ Wongnai POS ให้เห็นตารางเมนู (หมวดที่มีเมนูอย่างน้อย 2 แถว)", () -> {
            mode = M_GRID; pts.clear();
            JSONObject g = d().optJSONObject("grid");
            cols = g == null ? 5 : g.optInt("cols", 5); rows = g == null ? 4 : g.optInt("rows", 4);
            gridSet = g != null;   // มีกรอบเดิม → เปิดมาปรับละเอียดต่อได้เลย
            if (g != null) { gx0 = (float) g.optDouble("x0"); gy0 = (float) g.optDouble("y0"); gdx = (float) g.optDouble("dx"); gdy = (float) g.optDouble("dy"); }
            openOv();
        });
    }

    public void teachPage(final int idx) {
        if (!hasGrid()) { Toast.makeText(c, "ตั้งกรอบตารางเมนูก่อน", Toast.LENGTH_LONG).show(); return; }
        arm("กดเลือกหมวดที่จะสอนใน Wongnai POS ให้เห็นเมนูของหมวดนั้นก่อน", () -> {
            mode = M_PAGE; pageIdx = idx; tabPt = null; binds.clear(); bindOrder.clear(); popFlag.clear(); candI = 0;
            web();
            candCat = !presetCat.isEmpty() ? presetCat : idx >= 0 ? pageCat(idx) : ""; presetCat = "";   // สอนใหม่ → ถามเฉพาะเมนูของหมวดเดิม · หมวดใหม่ → เลือกหมวดจากปุ่มบนแถบ
            buildCand();
            openOv();
        });
    }

    private String candCat = "";   // หมวดบนเว็บที่กำลังสอน ("" = ทุกหมวด)

    /** รายชื่อเมนูที่จะถามให้ผูก: เฉพาะหมวดที่เลือก และยังไม่ถูกผูกในหมวดอื่น */
    private void buildCand() {
        web();
        List<String> taken = new ArrayList<>();
        JSONArray ps = pages();
        for (int i = 0; i < ps.length(); i++) {
            if (i == pageIdx) continue;
            JSONObject cells = ps.optJSONObject(i) == null ? null : ps.optJSONObject(i).optJSONObject("cells");
            if (cells == null) continue;
            java.util.Iterator<String> it = cells.keys();
            while (it.hasNext()) taken.add(norm(cells.optString(it.next())));
        }
        cand = new ArrayList<>();
        for (String n : webNames) {
            if (!candCat.isEmpty() && !candCat.equals(webCat.get(n))) continue;
            if (!taken.contains(n) && !cand.contains(n)) cand.add(n);
        }
        if (candCat.isEmpty()) {   // ชื่อที่เจอในออเดอร์แต่ไม่มีบนเว็บ (ไม่รู้หมวด) → ถามเฉพาะตอนเลือก "ทุกหมวด"
            List<String> opts = allOptNames();
            for (String n0 : host.orderNames()) { String n = norm(n0); if (!n.isEmpty() && !taken.contains(n) && !cand.contains(n) && !opts.contains(n) && !knownName(n)) cand.add(n); }
        }
        candI = 0;
    }

    /** หมวดบนเว็บของหน้าที่สอนไว้ (ดูจากเมนูที่ผูก) */
    private String pageCat(int idx) {
        web();
        JSONObject p = pages().optJSONObject(idx);
        JSONObject cells = p == null ? null : p.optJSONObject("cells");
        if (cells == null) return "";
        Map<String, Integer> cnt = new HashMap<>(); String best = ""; int bestN = 0;
        java.util.Iterator<String> it = cells.keys();
        while (it.hasNext()) {
            String v = webCat.get(norm(cells.optString(it.next())));
            if (v == null) continue;
            int n = (cnt.containsKey(v) ? cnt.get(v) : 0) + 1; cnt.put(v, n);
            if (n > bestN) { bestN = n; best = v; }
        }
        return best;
    }

    /** เมนูที่ผูกไว้ในหมวดนี้ เรียงตามช่อง (ไว้แสดงเป็นรายการ) */
    public List<String> pageMenuList(int idx) {
        List<String> out = new ArrayList<>();
        JSONObject p = pages().optJSONObject(idx);
        JSONObject cells = p == null ? null : p.optJSONObject("cells");
        if (cells == null) return out;
        List<Integer> ks = new ArrayList<>();
        java.util.Iterator<String> it = cells.keys();
        while (it.hasNext()) { try { ks.add(Integer.parseInt(it.next())); } catch (Exception ignored) {} }
        java.util.Collections.sort(ks);
        for (int k : ks) { String n = cells.optString(String.valueOf(k)); out.add("ช่อง " + (k + 1) + " · " + n + (hasPopup(n) ? "  🪟" : "")); }
        return out;
    }

    /** เมนูที่ยังไม่ได้ผูกกับช่องไหนเลย → "หมวด · ชื่อเมนู" */
    public List<String> missing() {
        web();
        List<String> out = new ArrayList<>();
        for (String n : webNames) if (find(n) == null) out.add(webCat.get(n) + " · " + n);
        List<String> opts = allOptNames();
        for (String n0 : host.orderNames()) {
            String n = norm(n0);
            if (n.isEmpty() || opts.contains(n) || webNames.contains(n) || knownName(n)) continue;
            if (find(n) == null) out.add("จากออเดอร์ · " + n);
        }
        return out;
    }

    public List<String> cats() { web(); return new ArrayList<>(webCats); }

    /** เมนูของหมวดนี้ → {ชื่อ, "ช่อง N" หรือ "" ถ้ายังไม่ผูก, "1" ถ้ามีป๊อปอัป} */
    public List<String[]> catItems(String cat) {
        web();
        List<String[]> out = new ArrayList<>();
        for (String n : webNames) {
            if (!cat.equals(webCat.get(n))) continue;
            int[] at = find(n);
            out.add(new String[]{ n, at == null ? "" : "ช่อง " + (at[1] + 1), hasPopup(n) ? "1" : "0" });
        }
        return out;
    }

    /** หน้าที่สอนไว้ของหมวดนี้ (-1 = ยังไม่เคยสอน) */
    public int pageOfCat(String cat) {
        for (int i = 0; i < pageCount(); i++) if (cat.equals(pageCat(i))) return i;
        return -1;
    }

    public List<Integer> otherPages() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < pageCount(); i++) if (pageCat(i).isEmpty()) out.add(i);
        return out;
    }

    public int boundCount() {
        int n = 0;
        JSONArray ps = pages();
        for (int i = 0; i < ps.length(); i++) { JSONObject cells = ps.optJSONObject(i) == null ? null : ps.optJSONObject(i).optJSONObject("cells"); if (cells != null) n += cells.length(); }
        return n;
    }

    public void teachPage(final int idx, final String cat) { presetCat = cat == null ? "" : cat; teachPage(idx); }
    private String presetCat = "";

    public void teachPop() {
        arm("แตะเมนูที่มีตัวเลือก (เช่น กุ้งเผา 1 กิโล) ใน Wongnai POS ให้ป๊อปอัปเปิดค้างไว้ก่อน", () -> { mode = M_POP; pts.clear(); openOv(); });
    }

    public void teachSeq(final String key, final String title, String hint) {
        arm(hint, () -> { mode = M_SEQ; seqKey = key; seqTitle = title; pts.clear(); openOv(); });
    }

    /** สอนค่าส่ง: หมวดค่าส่ง → ช่องค่าส่ง → แป้นราคา → ตกลง → รายการในบิล → แก้ไข (แตะจริงไปทีละขั้น) */
    public void teachShip() {
        if (!TapService.ready()) { Toast.makeText(c, "เปิดสิทธิ์แตะจอก่อน (ปุ่ม ⚠️ ด้านบน)", Toast.LENGTH_LONG).show(); return; }
        arm("ลบบิลใน Wongnai POS ให้ว่างก่อน แล้วเปิดหน้า \"สั่งและชำระเงิน\" — ตอนสอน แอปจะแตะจริงไปทีละขั้น และใส่ค่าส่งทดลอง 20 บาท", () -> { mode = M_SHIP; pts.clear(); openOv(); });
    }

    /** ส่งการแตะต่อให้ Wongnai POS จริง (ปิดการรับแตะของชั้นสอนชั่วคราว) */
    private void forward(final List<float[]> taps) {
        if (!TapService.ready() || ov == null || taps.isEmpty()) return;
        ovParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(ov, ovParams); } catch (Exception ignored) {}
        int t = 180;
        for (final float[] p : taps) { ui.postDelayed(() -> TapService.tap(p[0], p[1]), t); t += 450; }
        ui.postDelayed(() -> {
            if (ov == null) return;
            ovParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(ov, ovParams); } catch (Exception ignored) {}
        }, t + 150);
    }

    /** ตำแหน่งปุ่มเลขบนแป้นราคา คำนวณจากปุ่ม 7, 9, 1 */
    private static float[] digitKey(float[] k7, float[] k9, float[] k1, char ch) {
        float dx = (k9[0] - k7[0]) / 2f, dy = (k1[1] - k7[1]) / 2f;
        int col, rw;
        switch (ch) {
            case '7': col = 0; rw = 0; break; case '8': col = 1; rw = 0; break; case '9': col = 2; rw = 0; break;
            case '4': col = 0; rw = 1; break; case '5': col = 1; rw = 1; break; case '6': col = 2; rw = 1; break;
            case '1': col = 0; rw = 2; break; case '2': col = 1; rw = 2; break; case '3': col = 2; rw = 2; break;
            default: col = 1; rw = 3;
        }
        return new float[]{ k7[0] + col * dx, k7[1] + rw * dy };
    }

    private void openOv() {
        removeOv();
        ov = new FrameLayout(c);
        draw = new DrawView(c);
        ov.addView(draw, new FrameLayout.LayoutParams(MATCH, MATCH));
        ov.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_UP) onTap(ev.getRawX(), ev.getRawY());
            return true;
        });
        ovParams = new WindowManager.LayoutParams(MATCH, MATCH, wtype,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        ovParams.gravity = Gravity.TOP | Gravity.START;
        if (android.os.Build.VERSION.SDK_INT >= 28) ovParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        try { wm.addView(ov, ovParams); } catch (Exception e) { ov = null; host.bubbles(true); host.done(); return; }
        rebuildBar();
    }

    private void closeOv(boolean saved) {
        removeOv();
        host.bubbles(true);
        if (saved) Toast.makeText(c, "บันทึกตำแหน่งแล้ว", Toast.LENGTH_SHORT).show();
        host.done();
    }

    private String prompt() {
        switch (mode) {
            case M_GRID:
                if (gridSet) return "ปรับให้กรอบม่วงตรงช่อง: ลูกศร = เลื่อนทั้งตาราง · ↔ ↕ = ระยะห่างช่อง — แล้วกด ✓ บันทึก (↶ = แตะ 3 จุดใหม่)";
                if (pts.size() == 0) return "① แตะกลาง \"ช่องเมนูแรก\" (ซ้ายบน)";
                if (pts.size() == 1) return "② แตะกลาง \"ช่องขวาสุดของแถวแรก\"";
                if (pts.size() == 2) return "③ แตะกลาง \"ช่องแรกของแถวที่ 2\"";
                return "กรอบม่วงตรงกับช่องเมนูไหม? ปรับจำนวนช่อง/แถว แล้วกด ✓ บันทึก";
            case M_PAGE:
                if (tabPt == null) return "① เลือกหมวดที่จะสอน (ปุ่มม่วง) แล้วแตะที่ \"แท็บของหมวดนี้\" บนแถบหมวดของ POS";
                if (candI < cand.size()) return (candCat.isEmpty() ? "" : "[" + candCat + "] ") + "แตะช่องของ: " + cand.get(candI) + "  (" + (candI + 1) + "/" + cand.size() + ")";
                return "ครบทุกเมนูแล้ว — กด ✓ บันทึก";
            case M_POP:
                if (pts.size() < POP_LABELS.length) return "แตะ: " + POP_LABELS[pts.size()];
                return "ครบแล้ว — กด ✓ บันทึก";
            case M_SHIP:
                if (pts.size() < SHIP_LABELS.length) return (pts.size() + 1) + "/" + SHIP_LABELS.length + " แตะ: " + SHIP_LABELS[pts.size()];
                return "ครบแล้ว — กด ✓ บันทึก (แล้วลบบิลทดลองใน POS ทิ้ง)";
            default:
                return seqTitle + " — แตะตามลำดับที่ต้องกด (" + pts.size() + " จุด) แล้วกด ✓ บันทึก";
        }
    }

    private void rebuildBar() {
        if (ov == null) return;
        if (bar != null) ov.removeView(bar);
        LinearLayout wrap = col(c);
        bar = row(c);
        bar.setBackground(glass(c, DARK, 14, 0));
        bar.setPadding(dp(c, 14), dp(c, 9), dp(c, 10), dp(c, 9));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClickable(true);
        TextView pr = text(c, prompt(), 14.5f, true, WHITE);
        pr.setMaxLines(2);
        bar.addView(pr, lpw(1));

        if (mode == M_GRID) {
            TextView c1 = pbtn("ช่อง/แถว −", 0xFF3A4150); Fx.onTap(c1, () -> { setCols(cols - 1); refresh(); }); bar.addView(c1);
            TextView cv = pbtn(String.valueOf(cols), PURPLE); bar.addView(cv);
            TextView c2 = pbtn("+", 0xFF3A4150); Fx.onTap(c2, () -> { setCols(cols + 1); refresh(); }); bar.addView(c2);
            TextView r1 = pbtn("แถว −", 0xFF3A4150); Fx.onTap(r1, () -> { rows = Math.max(1, rows - 1); refresh(); }); bar.addView(r1);
            TextView rv = pbtn(String.valueOf(rows), PURPLE); bar.addView(rv);
            TextView r2 = pbtn("+", 0xFF3A4150); Fx.onTap(r2, () -> { rows = Math.min(8, rows + 1); refresh(); }); bar.addView(r2);
        }
        if (mode == M_PAGE && bindOrder.isEmpty() && !webCats.isEmpty()) {
            List<String> cs = new ArrayList<>(webCats); cs.add("");
            for (final String cc : cs) {
                TextView cb = pbtn(cc.isEmpty() ? "ทุกหมวด" : cc, cc.equals(candCat) ? PURPLE : 0xFF3A4150);
                Fx.onTap(cb, () -> { candCat = cc; buildCand(); refresh(); });
                bar.addView(cb);
            }
        }
        if (mode == M_PAGE && tabPt != null && candI < cand.size()) {
            final String cur = cand.get(candI);
            final boolean pf = popFlag.containsKey(cur) ? popFlag.get(cur) : hasPopup(cur);
            TextView pp = pbtn(pf ? "🪟 มีป๊อปอัป" : "ไม่มีป๊อปอัป", pf ? PURPLE : 0xFF3A4150);
            Fx.onTap(pp, () -> { popFlag.put(cur, !pf); refresh(); });
            bar.addView(pp);
            TextView sk = pbtn("ข้าม ›", 0xFF3A4150);
            Fx.onTap(sk, () -> { candI++; refresh(); });
            bar.addView(sk);
        }
        if (mode == M_POP && pts.size() >= 3 && pts.size() < POP_LABELS.length) {
            TextView sk = pbtn("ไม่มีแถวนี้ ›", 0xFF3A4150);
            Fx.onTap(sk, () -> { pts.add(null); refresh(); });
            bar.addView(sk);
        }
        TextView un = pbtn("↶ ย้อน", 0xFF3A4150); Fx.onTap(un, this::undo); bar.addView(un);
        TextView a1 = pbtn("◐ ใส", 0xFF3A4150); Fx.onTap(a1, () -> { veilA = Math.max(0, veilA - 40); refresh(); }); bar.addView(a1);
        TextView a2 = pbtn("◑ ทึบ", 0xFF3A4150); Fx.onTap(a2, () -> { veilA = Math.min(200, veilA + 40); refresh(); }); bar.addView(a2);
        TextView mv = pbtn("⇅", 0xFF3A4150); Fx.onTap(mv, () -> { barTop = !barTop; refresh(); }); bar.addView(mv);
        TextView cx = pbtn("ยกเลิก", RED); Fx.onTap(cx, () -> closeOv(false)); bar.addView(cx);
        TextView ok = pbtn("✓ บันทึก", GREEN); Fx.onTap(ok, this::saveTeach); bar.addView(ok);

        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(MATCH, WRAP);
        bl.gravity = barTop ? Gravity.TOP : Gravity.BOTTOM;
        bl.leftMargin = bl.rightMargin = dp(c, 10); bl.topMargin = bl.bottomMargin = dp(c, 8);
        if (mode == M_GRID && gridSet) {
            LinearLayout adj = row(c);
            adj.setBackground(glass(c, DARK, 14, 0));
            adj.setPadding(dp(c, 14), dp(c, 8), dp(c, 10), dp(c, 8));
            adj.setGravity(Gravity.CENTER_VERTICAL);
            adj.setClickable(true);
            adj.addView(text(c, "เลื่อนตาราง", 12.5f, true, 0xFFBFC5D0));
            adj.addView(nudge("◀", -3, 0, 0, 0)); adj.addView(nudge("▶", 3, 0, 0, 0)); adj.addView(nudge("▲", 0, -3, 0, 0)); adj.addView(nudge("▼", 0, 3, 0, 0));
            TextView s1 = text(c, "     ระยะห่างแนวนอน ↔", 12.5f, true, 0xFFBFC5D0); adj.addView(s1);
            adj.addView(nudge("แคบ −", 0, 0, -1, 0)); adj.addView(nudge("กว้าง +", 0, 0, 1, 0));
            TextView s2 = text(c, "     ระยะห่างแนวตั้ง ↕", 12.5f, true, 0xFFBFC5D0); adj.addView(s2);
            adj.addView(nudge("แคบ −", 0, 0, 0, -1)); adj.addView(nudge("กว้าง +", 0, 0, 0, 1));
            LinearLayout.LayoutParams al = lp(MATCH, WRAP); al.bottomMargin = dp(c, 6);
            wrap.addView(adj, al);
        }
        wrap.addView(bar, lp(MATCH, WRAP));
        bar = wrap;
        ov.addView(bar, bl);
    }

    private void setCols(int n) {
        n = Math.max(2, Math.min(10, n));
        if (gridSet && cols > 1) { float w = gdx * (cols - 1); gdx = w / (n - 1); }   // คงความกว้างรวมของตารางไว้
        cols = n;
    }

    /** ปุ่มปรับละเอียด (กดค้างไม่ได้ แต่กดรัว ๆ ได้ ไม่มีหน่วง) */
    private TextView nudge(String label, final float mx, final float my, final float sx, final float sy) {
        TextView t = pbtn(label, 0xFF3A4150);
        t.setOnClickListener(v -> {
            gx0 += mx; gy0 += my;
            gdx = Math.max(20, gdx + sx); gdy = Math.max(20, gdy + sy);
            if (draw != null) draw.invalidate();
        });
        return t;
    }

    private void refresh() { rebuildBar(); if (draw != null) draw.invalidate(); }

    private void onTap(float x, float y) {
        switch (mode) {
            case M_GRID:
                if (gridSet) break;
                if (pts.size() < 3) pts.add(new float[]{ x, y });
                if (pts.size() == 3) {
                    gx0 = pts.get(0)[0]; gy0 = pts.get(0)[1];
                    gdx = (pts.get(1)[0] - pts.get(0)[0]) / Math.max(1, cols - 1); gdy = pts.get(2)[1] - pts.get(0)[1];
                    gridSet = true;
                }
                break;
            case M_PAGE:
                if (tabPt == null) { tabPt = new float[]{ x, y }; break; }
                if (candI >= cand.size()) break;
                JSONObject g = d().optJSONObject("grid");
                if (g == null) break;
                int gc = g.optInt("cols", 5), gr = g.optInt("rows", 4);
                int col = (int) Math.round((x - g.optDouble("x0")) / g.optDouble("dx"));
                int rw = (int) Math.round((y - g.optDouble("y0")) / g.optDouble("dy"));
                if (col < 0 || col >= gc || rw < 0 || rw >= gr) { Toast.makeText(c, "แตะในกรอบช่องเมนู", Toast.LENGTH_SHORT).show(); break; }
                int idx = rw * gc + col;
                if (binds.containsKey(idx)) bindOrder.remove(Integer.valueOf(idx));
                binds.put(idx, cand.get(candI));
                bindOrder.add(idx);
                candI++;
                break;
            case M_POP:
                if (pts.size() < POP_LABELS.length) pts.add(new float[]{ x, y });
                break;
            case M_SHIP:
                if (pts.size() >= SHIP_LABELS.length) break;
                pts.add(new float[]{ x, y });
                List<float[]> fw = new ArrayList<>();
                if (SHIP_FWD[pts.size() - 1]) fw.add(new float[]{ x, y });
                if (pts.size() == 5) {   // ได้ปุ่ม 7, 9, 1 ครบ → ใส่ราคาทดลอง 20 ให้เอง
                    fw.add(digitKey(pts.get(2), pts.get(3), pts.get(4), '2'));
                    fw.add(digitKey(pts.get(2), pts.get(3), pts.get(4), '0'));
                }
                forward(fw);
                break;
            default:
                if (pts.size() < 12) {
                    pts.add(new float[]{ x, y });
                    List<float[]> one = new ArrayList<>(); one.add(new float[]{ x, y });
                    forward(one);   // ขั้นตอนเริ่มบิล/จบบิล: แตะจริงไปด้วย เพื่อให้เห็นหน้าจอขั้นถัดไป
                }
        }
        refresh();
    }

    private void undo() {
        if (mode == M_PAGE) {
            if (!bindOrder.isEmpty()) {
                Integer idx = bindOrder.remove(bindOrder.size() - 1);
                String n = binds.remove(idx);
                int i = cand.indexOf(n);
                if (i >= 0) candI = i;
            } else if (candI > 0) candI--;
            else tabPt = null;
        } else if (mode == M_GRID && gridSet) { gridSet = false; pts.clear(); }
        else if (!pts.isEmpty()) pts.remove(pts.size() - 1);
        refresh();
    }

    private static JSONArray pt(float[] p) throws Exception { return new JSONArray().put((double) p[0]).put((double) p[1]); }

    private void saveTeach() {
        try {
            if (mode == M_GRID) {
                if (!gridSet) { Toast.makeText(c, "แตะให้ครบ 3 จุดก่อน", Toast.LENGTH_SHORT).show(); return; }
                float dx = gdx, dy = gdy;
                if (dx < 20 || dy < 20) { Toast.makeText(c, "ระยะห่างช่องน้อยเกินไป — ลองแตะใหม่", Toast.LENGTH_LONG).show(); return; }
                JSONObject g = new JSONObject();
                g.put("x0", (double) gx0); g.put("y0", (double) gy0); g.put("dx", (double) dx); g.put("dy", (double) dy); g.put("cols", cols); g.put("rows", rows);
                d().put("grid", g);
            } else if (mode == M_PAGE) {
                if (tabPt == null || binds.isEmpty()) { Toast.makeText(c, "ยังไม่ได้ผูกเมนูเลย", Toast.LENGTH_SHORT).show(); return; }
                JSONObject p = new JSONObject();
                p.put("tx", (double) tabPt[0]); p.put("ty", (double) tabPt[1]);
                JSONObject cells = new JSONObject();
                for (Map.Entry<Integer, String> e : binds.entrySet()) cells.put(String.valueOf(e.getKey()), e.getValue());
                p.put("cells", cells);
                JSONArray ps = pages();
                if (pageIdx >= 0 && pageIdx < ps.length()) ps.put(pageIdx, p); else ps.put(p);
                JSONObject pop = d().optJSONObject("popup");
                if (pop == null) { pop = new JSONObject(); d().put("popup", pop); }
                for (String n : binds.values()) pop.put(n, popFlag.containsKey(n) ? popFlag.get(n) : hasPopup(n));
            } else if (mode == M_POP) {
                if (pts.size() < 3 || pts.get(0) == null || pts.get(1) == null) { Toast.makeText(c, "ต้องมีอย่างน้อย: ปุ่ม +, ปุ่มเพิ่ม, ตัวเลือกแถว 1", Toast.LENGTH_LONG).show(); return; }
                JSONObject p = new JSONObject();
                p.put("plus", pt(pts.get(0))); p.put("add", pt(pts.get(1)));
                for (int i = 2; i < pts.size(); i++) if (pts.get(i) != null) p.put("o" + (i - 2), pt(pts.get(i)));
                d().put("pop", p);
            } else if (mode == M_SHIP) {
                if (pts.size() < SHIP_LABELS.length) { Toast.makeText(c, "ยังแตะไม่ครบ " + SHIP_LABELS.length + " ขั้น", Toast.LENGTH_SHORT).show(); return; }
                JSONObject sh = new JSONObject();
                for (int i = 0; i < SHIP_KEYS.length; i++) sh.put(SHIP_KEYS[i], pt(pts.get(i)));
                d().put("ship", sh);
            } else {
                JSONArray a = new JSONArray();
                for (float[] p : pts) if (p != null) a.put(pt(p));
                d().put(seqKey, a);
            }
            save();
            closeOv(true);
        } catch (Exception e) { Toast.makeText(c, "บันทึกไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    public void removePage(int idx) {
        JSONArray ps = pages(), n = new JSONArray();
        for (int i = 0; i < ps.length(); i++) if (i != idx) n.put(ps.opt(i));
        try { d().put("pages", n); } catch (Exception ignored) {}
        save();
    }

    /** ชื่อหมวด (เดาจากเมนูที่ผูก) + จำนวนเมนู */
    public String pageLabel(int idx) {
        web();
        JSONObject p = pages().optJSONObject(idx);
        JSONObject cells = p == null ? null : p.optJSONObject("cells");
        int n = cells == null ? 0 : cells.length();
        String cat = "";
        if (cells != null) { java.util.Iterator<String> it = cells.keys(); while (it.hasNext() && cat.isEmpty()) { String v = webCat.get(norm(cells.optString(it.next()))); if (v != null) cat = v; } }
        return "หมวดที่ " + (idx + 1) + (cat.isEmpty() ? "" : " · " + cat) + " — ผูกแล้ว " + n + " เมนู";
    }
    public String pageMenus(int idx) {
        JSONObject p = pages().optJSONObject(idx);
        JSONObject cells = p == null ? null : p.optJSONObject("cells");
        if (cells == null) return "";
        List<Integer> ks = new ArrayList<>();
        java.util.Iterator<String> it = cells.keys();
        while (it.hasNext()) { try { ks.add(Integer.parseInt(it.next())); } catch (Exception ignored) {} }
        java.util.Collections.sort(ks);
        StringBuilder sb = new StringBuilder();
        for (int k : ks) { if (sb.length() > 0) sb.append(" · "); sb.append("[").append(k + 1).append("] ").append(cells.optString(String.valueOf(k))).append(hasPopup(cells.optString(String.valueOf(k))) ? " 🪟" : ""); }
        return sb.toString();
    }

    /* ---------- วาดหมุด/กรอบ ---------- */
    private class DrawView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] loc = new int[2];
        DrawView(Context ctx) { super(ctx); }

        private void pin(Canvas cv, float[] raw, String label, int color) {
            if (raw == null) return;
            float x = raw[0] - loc[0], y = raw[1] - loc[1], r = dp(c, 17);
            p.setStyle(Paint.Style.FILL); p.setColor((color & 0x00FFFFFF) | 0x66000000); cv.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(c, 3)); p.setColor(color); cv.drawCircle(x, y, r, p);
            p.setStrokeWidth(dp(c, 1.5f)); cv.drawLine(x - r * 1.5f, y, x + r * 1.5f, y, p); cv.drawLine(x, y - r * 1.5f, x, y + r * 1.5f, p);
            p.setStyle(Paint.Style.FILL); p.setColor(WHITE); p.setTextSize(dp(c, 13)); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.LEFT);
            p.setShadowLayer(dp(c, 2), 0, 0, 0xFF000000);
            cv.drawText(label, x + r + dp(c, 4), y - r, p);
            p.clearShadowLayer();
        }

        private void cells(Canvas cv, float x0, float y0, float dx, float dy, int gc, int gr, boolean labels) {
            float w = dx * 0.90f, h = dy * 0.90f;
            for (int i = 0; i < gc * gr; i++) {
                float cx = x0 + (i % gc) * dx - loc[0], cy = y0 + (i / gc) * dy - loc[1];
                RectF rc = new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
                String bound = labels ? binds.get(i) : null;
                boolean last = labels && !bindOrder.isEmpty() && bindOrder.get(bindOrder.size() - 1) == i;
                p.setStyle(Paint.Style.FILL); p.setColor(bound != null ? (last ? 0x55F05A28 : 0x44139A4B) : 0x227C3AED); cv.drawRoundRect(rc, dp(c, 8), dp(c, 8), p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(c, 2.5f)); p.setColor(bound != null ? (last ? ORANGE : GREEN) : PURPLE); cv.drawRoundRect(rc, dp(c, 8), dp(c, 8), p);
                p.setStyle(Paint.Style.FILL); p.setColor(WHITE); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.CENTER);
                p.setShadowLayer(dp(c, 2), 0, 0, 0xFF000000);
                p.setTextSize(dp(c, 22)); cv.drawText(String.valueOf(i + 1), cx, cy - dp(c, 2), p);
                if (bound != null) {
                    p.setTextSize(dp(c, 11.5f));
                    String s = bound;
                    while (s.length() > 3 && p.measureText(s) > w - dp(c, 8)) s = s.substring(0, s.length() - 2);
                    if (!s.equals(bound)) s = s + "…";
                    cv.drawText(s, cx, cy + dp(c, 18), p);
                }
                p.clearShadowLayer();
            }
        }

        @Override protected void onDraw(Canvas cv) {
            getLocationOnScreen(loc);
            cv.drawColor((veilA << 24) | 0x1F2430);
            if (mode == M_GRID) {
                if (gridSet) cells(cv, gx0, gy0, gdx, gdy, cols, rows, false);
                else for (int i = 0; i < pts.size(); i++) pin(cv, pts.get(i), String.valueOf(i + 1), ORANGE);
            } else if (mode == M_PAGE) {
                JSONObject g = d().optJSONObject("grid");
                if (g != null) cells(cv, (float) g.optDouble("x0"), (float) g.optDouble("y0"), (float) g.optDouble("dx"), (float) g.optDouble("dy"), g.optInt("cols", 5), g.optInt("rows", 4), true);
                pin(cv, tabPt, "แท็บหมวด", ORANGE);
            } else if (mode == M_POP) {
                for (int i = 0; i < pts.size(); i++) pin(cv, pts.get(i), POP_LABELS[i], i < 2 ? ORANGE : PURPLE);
            } else if (mode == M_SHIP) {
                for (int i = 0; i < pts.size(); i++) pin(cv, pts.get(i), String.valueOf(i + 1), ORANGE);
            } else {
                for (int i = 0; i < pts.size(); i++) pin(cv, pts.get(i), String.valueOf(i + 1), ORANGE);
            }
        }
    }

    /* ======================= คีย์จริง ======================= */

    private static class Step { float x, y; String label; int wait; String text; int kind;   // kind: 0 แตะ · 1 ใส่ข้อความ (รอบแรก) · 2 แตะเฉพาะเมื่อยังใส่ไม่ได้ · 3 ใส่ข้อความรอบสอง
        Step(float[] p, String l, int w) { x = p == null ? -1 : p[0]; y = p == null ? -1 : p[1]; label = l; wait = w; } }

    private boolean abort = false;
    public int speed() { return Cloud.prefs(c).getInt("ak_speed", 600); }
    public void setSpeed(int ms) { Cloud.prefs(c).edit().putInt("ak_speed", ms).apply(); }

    private float[] jp(JSONArray a) { return a == null || a.length() < 2 ? null : new float[]{ (float) a.optDouble(0), (float) a.optDouble(1) }; }

    public void openAccessSettings() {
        try { Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(i); }
        catch (Exception e) { Toast.makeText(c, "เปิดหน้าตั้งค่าไม่ได้ — เข้า ตั้งค่า > การช่วยเหลือพิเศษ เอง", Toast.LENGTH_LONG).show(); }
    }

    /** เริ่มคีย์ออเดอร์ 1 ใบ — คืน false ถ้ายังไม่พร้อม (และแจ้งเหตุผลแล้ว) */
    public boolean run(List<String> lines, String label, String place) {
        if (busy()) return false;
        if (!TapService.ready()) { Toast.makeText(c, "ยังไม่ได้เปิดสิทธิ์ \"การช่วยเหลือพิเศษ\" ให้ POS ออเดอร์ — เปิดในหน้าตั้งค่าที่กำลังจะขึ้น", Toast.LENGTH_LONG).show(); openAccessSettings(); return false; }
        if (!hasGrid() || pageCount() == 0) { Toast.makeText(c, "ยังไม่ได้สอนตำแหน่งเมนู — ไปที่ ตั้งค่า > คีย์อัตโนมัติ", Toast.LENGTH_LONG).show(); return false; }
        web();
        final int sp = speed();
        final List<Step> steps = new ArrayList<>();
        final List<String> manual = new ArrayList<>();
        int keyed = 0;
        JSONArray st = d().optJSONArray("start");
        if (st != null) for (int i = 0; i < st.length(); i++) { float[] p = jp(st.optJSONArray(i)); if (p != null) steps.add(new Step(p, "เริ่มบิล", sp + 300)); }
        // ---- ค่าส่ง (คีย์ก่อนเมนู เพื่อให้เป็นรายการแรกของบิล → ตำแหน่งคงที่) ----
        int fee = -1;
        for (String ln : lines) {
            String t = ln == null ? "" : ln.trim();
            if (!t.startsWith("ค่าส่ง")) continue;
            java.util.regex.Matcher fm = java.util.regex.Pattern.compile("(\\d[\\d,]*)\\s*บาท").matcher(t);
            if (fm.find()) { try { fee = Integer.parseInt(fm.group(1).replace(",", "")); } catch (Exception ignored) {} }
        }
        boolean shipKeyed = false;
        if (fee > 0) {
            JSONObject sh = d().optJSONObject("ship");
            if (sh == null) manual.add("ค่าส่ง " + fee + " บาท (ยังไม่ได้สอนค่าส่ง)");
            else {
                float[] k7 = jp(sh.optJSONArray("k7")), k9 = jp(sh.optJSONArray("k9")), k1 = jp(sh.optJSONArray("k1"));
                steps.add(new Step(jp(sh.optJSONArray("tab")), "หมวดค่าส่ง", sp + 400));
                steps.add(new Step(jp(sh.optJSONArray("tile")), "ค่าส่ง", sp + 500));
                for (char ch : String.valueOf(fee).toCharArray()) steps.add(new Step(digitKey(k7, k9, k1, ch), "ค่าส่ง " + fee, Math.max(300, sp / 2)));
                steps.add(new Step(jp(sh.optJSONArray("ok")), "ตกลง", sp + 500));
                String addr = place == null ? "" : place.trim();
                if (!addr.isEmpty()) {
                    steps.add(new Step(jp(sh.optJSONArray("line")), "เปิดรายการค่าส่ง", sp + 600));
                    float[] notePt = jp(sh.optJSONArray("note"));
                    Step t1 = new Step(notePt, "ใส่ที่อยู่: " + addr, sp); t1.text = addr; t1.kind = 1; steps.add(t1);
                    Step t2 = new Step(notePt, "แตะช่องเพิ่มโน้ต", sp + 400); t2.kind = 2; steps.add(t2);
                    Step t3 = new Step(notePt, "ใส่ที่อยู่: " + addr, sp); t3.text = addr; t3.kind = 3; steps.add(t3);
                    steps.add(new Step(jp(sh.optJSONArray("edit")), "แก้ไข", sp + 500));
                }
                shipKeyed = true;
            }
        }
        JSONObject pop = d().optJSONObject("pop");
        List<String> optNames = allOptNames();
        int curPage = -1;
        for (Item it : parse(lines)) {
            int[] at = find(it.name);
            if (at == null) { if (!optNames.contains(it.name)) manual.add("×" + it.qty + " " + it.name + " (ยังไม่ได้สอน)"); continue; }
            final String bn = lastBound.isEmpty() ? it.name : lastBound;   // ชื่อตามที่ผูกไว้ (ใช้เช็คป๊อปอัป/ตัวเลือก)
            float[] cell = cellCenter(at[1]);
            JSONObject pg = pages().optJSONObject(at[0]);
            if (cell == null || pg == null) { manual.add("×" + it.qty + " " + it.name); continue; }
            if (at[0] != curPage) { steps.add(new Step(new float[]{ (float) pg.optDouble("tx"), (float) pg.optDouble("ty") }, "หมวด", sp + 400)); curPage = at[0]; }
            if (hasPopup(bn)) {
                if (pop == null) { manual.add("×" + it.qty + " " + it.name + " (ยังไม่ได้สอนปุ่มในป๊อปอัป)"); continue; }
                steps.add(new Step(cell, it.name, sp + 500));
                List<String> ol = webOpts.get(bn);
                List<String> check = ol != null ? ol : optNames;
                for (String on : check) {
                    if (on.isEmpty() || !it.note.contains(on)) continue;
                    int r = optRow(bn, on);
                    float[] op = r < 0 ? null : jp(pop.optJSONArray("o" + r));
                    if (op != null) steps.add(new Step(op, "+ " + on, sp));
                    else manual.add("ตัวเลือก \"" + on + "\" ของ " + it.name + " (ยังไม่ได้สอนแถวนี้)");
                }
                float[] plus = jp(pop.optJSONArray("plus"));
                for (int q = 1; q < it.qty && plus != null; q++) steps.add(new Step(plus, it.name + " +1", Math.max(250, sp / 2)));
                steps.add(new Step(jp(pop.optJSONArray("add")), "เพิ่ม " + it.name, sp + 400));
            } else {
                for (int q = 0; q < it.qty; q++) steps.add(new Step(cell, it.name + (it.qty > 1 ? " " + (q + 1) + "/" + it.qty : ""), sp));
            }
            keyed++;
            String extra = it.note;
            for (String on : optNames) extra = extra.replace(on, "");
            extra = extra.replace("·", "").replace(",", "").trim();
            if (!extra.isEmpty()) manual.add("โน้ตของ " + it.name + ": " + extra);
        }
        JSONArray en = d().optJSONArray("end");
        if ((keyed > 0 || shipKeyed) && en != null) for (int i = 0; i < en.length(); i++) { float[] p = jp(en.optJSONArray(i)); if (p != null) steps.add(new Step(p, "จบบิล", sp + 300)); }
        if (keyed == 0 && !shipKeyed) { Toast.makeText(c, "ออเดอร์นี้ไม่มีเมนูที่สอนตำแหน่งไว้เลย", Toast.LENGTH_LONG).show(); return false; }
        final String shipTxt = shipKeyed ? " + ค่าส่ง " + fee : "";

        abort = false;
        host.bubbles(false);
        final LinearLayout r = row(c);
        final TextView tv = text(c, "🤖 เตรียมคีย์ " + label + "…", 13.5f, true, WHITE);
        tv.setSingleLine(true); tv.setMaxWidth(dp(c, 420));
        r.addView(tv);
        final TextView stop = pbtn("■ หยุด", RED);
        Fx.onTap(stop, () -> abort = true);
        r.addView(stop);
        showPill(r);

        final int total = steps.size();
        final int keyedF = keyed;
        final int[] i = { 0 };
        final boolean[] textDone = { false };
        final Runnable[] next = new Runnable[1];
        next[0] = () -> {
            if (abort || i[0] >= total || !TapService.ready()) { finish(abort ? "⏹ หยุดแล้วที่ขั้น " + i[0] + "/" + total : "✅ คีย์ครบ " + keyedF + " เมนู" + shipTxt, manual, abort); return; }
            Step s = steps.get(i[0]);
            i[0]++;
            tv.setText("🤖 " + i[0] + "/" + total + " · " + s.label);
            if (s.kind == 1) {
                textDone[0] = TapService.setText(s.text);
                if (textDone[0]) { ui.postDelayed(next[0], s.wait); return; }
                ui.post(next[0]); return;
            } else if (s.kind == 2) {
                if (textDone[0] || s.x < 0) { ui.post(next[0]); return; }
                TapService.tap(s.x, s.y);
            } else if (s.kind == 3) {
                if (!textDone[0]) { textDone[0] = TapService.setText(s.text); if (!textDone[0]) manual.add("พิมพ์ที่อยู่ในโน้ตค่าส่งเอง: " + s.text); }
                else { ui.post(next[0]); return; }
            } else if (!TapService.tap(s.x, s.y)) { finish("⚠️ แตะไม่สำเร็จที่ขั้น " + i[0] + " — หยุด", manual, true); return; }
            ui.postDelayed(next[0], s.wait);
        };
        ui.postDelayed(next[0], 700);
        return true;
    }

    private void finish(String head, List<String> manual, boolean stopped) {
        LinearLayout box = col(c);
        box.addView(text(c, head + (stopped ? " — ตรวจบิลใน POS ก่อนทำต่อ" : " — ตรวจบิลใน POS ก่อนกดชำระ"), 14, true, WHITE));
        if (!manual.isEmpty()) {
            StringBuilder sb = new StringBuilder("ต้องคีย์เอง:");
            for (String m : manual) sb.append("\n• ").append(m);
            TextView t = text(c, sb.toString(), 12.5f, false, 0xFFFDE68A);
            t.setPadding(0, dp(c, 4), 0, 0); t.setMaxWidth(dp(c, 520));
            box.addView(t);
        }
        final LinearLayout r = row(c);
        r.addView(box);
        final boolean auto = !stopped && manual.isEmpty();   // คีย์ครบไม่มีอะไรค้าง → ปิดเองใน 10 วิ
        final TextView ok = pbtn(auto ? "ปิด (10)" : "ปิด", stopped ? RED : GREEN);
        Fx.onTap(ok, () -> { if (pill == r) { removePill(); host.bubbles(true); } });
        r.addView(ok);
        showPill(r);
        if (auto) {
            final int[] left = { 10 };
            final Runnable[] tick = new Runnable[1];
            tick[0] = () -> {
                if (pill != r) return;   // ถูกปิดไปแล้ว
                left[0]--;
                if (left[0] <= 0) { removePill(); host.bubbles(true); return; }
                ok.setText("ปิด (" + left[0] + ")");
                ui.postDelayed(tick[0], 1000);
            };
            ui.postDelayed(tick[0], 1000);
        }
    }

    /** ทดสอบแตะ 1 จุดกลางช่องแรก (เช็คว่าสิทธิ์ใช้ได้ + ตำแหน่งตรง) */
    public boolean accessOn() { return TapService.ready(); }
}
