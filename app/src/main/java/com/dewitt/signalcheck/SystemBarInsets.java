package com.dewitt.signalcheck;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;

/**
 * System-bar inset handling, framework APIs only (no androidx).
 *
 * Same lesson as Cassidy Lock v1.2.2: targetSdk 35 draws edge-to-edge,
 * so without consuming the system-bar insets the bottom content slides
 * under the navigation bar (gesture and three-button alike). Right after
 * setContentView, add the insets to the layout root's own padding,
 * preserving what the layout declared. The root here is the ScrollView,
 * so the inset becomes scroll padding and content can always be
 * scrolled fully clear of the nav bar. The base padding is captured
 * once and re-applied idempotently on every inset delivery.
 */
public final class SystemBarInsets {

    private SystemBarInsets() {
    }

    public static void applyToContentRoot(Activity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        applyTo(content.getChildAt(0));
    }

    public static void applyTo(final View view) {
        final int baseLeft = view.getPaddingLeft();
        final int baseTop = view.getPaddingTop();
        final int baseRight = view.getPaddingRight();
        final int baseBottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars =
                    insets.getInsets(android.view.WindowInsets.Type.systemBars());
            v.setPadding(baseLeft + bars.left, baseTop + bars.top,
                    baseRight + bars.right, baseBottom + bars.bottom);
            return insets;
        });
        view.requestApplyInsets();
    }
}
