package com.projectx.iris.app;

import android.content.Context;
import android.widget.ScrollView;

/** A scroll view that stays at its end while things are added or the keyboard opens, unless the user has scrolled away. */
final class EndScroll extends ScrollView {
    private boolean atEnd = true, inLayout;
    /** Runs when the user reaches or leaves the end. */
    Runnable moved;

    EndScroll(Context c) { super(c); }

    boolean atEnd() { return atEnd; }

    /** Goes to the end, now or as soon as the new content has been laid out. */
    void toEnd() {
        atEnd = true;
        scrollTo(0, end());
        requestLayout();
        if (moved != null) moved.run();
    }

    private int end() { return getChildCount() == 0 ? 0 : Math.max(0, getChildAt(0).getHeight() - getHeight() + getPaddingTop() + getPaddingBottom()); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        inLayout = true; // the position changes here as well, but not because the user wants it
        super.onLayout(changed, l, t, r, b);
        if (atEnd) scrollTo(0, end());
        inLayout = false;
    }

    @Override protected void onScrollChanged(int l, int t, int oldL, int oldT) {
        super.onScrollChanged(l, t, oldL, oldT);
        if (inLayout) return;
        boolean e = t >= end() - getResources().getDisplayMetrics().density * 40;
        if (e == atEnd) return;
        atEnd = e;
        if (moved != null) moved.run();
    }
}
