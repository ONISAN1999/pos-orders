package com.messespos.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/** บริการ "การช่วยเหลือพิเศษ" — ใช้แตะหน้าจอตามพิกัดเท่านั้น (ไม่อ่านเนื้อหาบนจอ) */
public class TapService extends AccessibilityService {
    static volatile TapService inst;

    @Override protected void onServiceConnected() { super.onServiceConnected(); inst = this; }
    @Override public boolean onUnbind(android.content.Intent i) { inst = null; return super.onUnbind(i); }
    @Override public void onDestroy() { inst = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    public static boolean ready() { return inst != null; }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 40) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditable(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    /** ใส่ข้อความลงช่องพิมพ์ช่องแรกของหน้าจอที่เปิดอยู่ (เช่น ช่อง "เพิ่มโน้ต") โดยไม่ต้องเปิดแป้นพิมพ์ */
    public static boolean setText(String t) {
        TapService s = inst;
        if (s == null) return false;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo n = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (n == null || !n.isEditable()) n = findEditable(root, 0);
            if (n == null) return false;
            Bundle b = new Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t);
            if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return true;
            // สำรอง: วางจากคลิปบอร์ด
            android.content.ClipboardManager cm = (android.content.ClipboardManager) s.getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(android.content.ClipData.newPlainText("addr", t));
            n.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            return n.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } catch (Exception e) { return false; }
    }

    /** แตะ 1 ครั้งที่พิกัดจอจริง (px) */
    public static boolean tap(float x, float y) {
        TapService s = inst;
        if (s == null) return false;
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, 70)).build();
            return s.dispatchGesture(g, null, null);
        } catch (Exception e) { return false; }
    }
}
