package com.messespos.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

/** บริการ "การช่วยเหลือพิเศษ" — ใช้แตะหน้าจอตามพิกัดเท่านั้น (ไม่อ่านเนื้อหาบนจอ) */
public class TapService extends AccessibilityService {
    static volatile TapService inst;

    @Override protected void onServiceConnected() { super.onServiceConnected(); inst = this; }
    @Override public boolean onUnbind(android.content.Intent i) { inst = null; return super.onUnbind(i); }
    @Override public void onDestroy() { inst = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    public static boolean ready() { return inst != null; }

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
