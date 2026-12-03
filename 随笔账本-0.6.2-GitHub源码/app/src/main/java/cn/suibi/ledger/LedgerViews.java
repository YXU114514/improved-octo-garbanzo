package cn.suibi.ledger;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

final class LedgerViews {
    static final int PAPER = 0xfff6f6f1;
    static final int CARD = 0xffffffff;
    static final int INK = 0xff172d27;
    static final int MUTED = 0xff52645d;
    static final int FOREST = 0xff124f3c;
    static final int PALE = 0xffe1eee5;
    static final int LINE = 0xffd9e1da;
    static final int WARM = 0xff775223;
    static final int WRAP = -2;
    static final int MATCH = -1;
    private final Context context;

    LedgerViews(Context context) {
        this.context = context;
    }

    FrameLayout window(Activity activity) {
        android.view.Window window = activity.getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setStatusBarColor(PAPER);
        window.setNavigationBarColor(PAPER);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(PAPER);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        activity.setContentView(root);
        return root;
    }

    LinearLayout tabs(boolean statistics, Runnable switchPage) {
        LinearLayout bar = row();
        bar.setBackgroundColor(CARD);
        pad(bar, 14, 4);
        String[] labels = {"账本", "预算和统计"};
        for (int i = 0; i < labels.length; i++) {
            TextView tab = button(labels[i], CARD, MUTED, switchPage);
            bar.addView(tab, weight());
            if (i == 0) gap(bar, 8);
        }
        selectTab(bar, statistics);
        return bar;
    }

    void selectTab(LinearLayout bar, boolean statistics) {
        for (int i = 0; i < bar.getChildCount(); i++) {
            if (!(bar.getChildAt(i) instanceof TextView)) continue;
            TextView tab = (TextView) bar.getChildAt(i);
            boolean selected = statistics == (i > 0);
            tab.setClickable(!selected);
            tab.setSelected(selected);
            tab.setTextColor(selected ? FOREST : MUTED);
            tab.setBackground(buttonBackground(selected ? PALE : CARD));
        }
    }

    int dp(int n) {
        return Math.round(n * context.getResources().getDisplayMetrics().density);
    }

    LinearLayout stack() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, WRAP, 1);
    }

    void pad(View view, int x, int y) {
        view.setPadding(dp(x), dp(y), dp(x), dp(y));
    }

    void gap(LinearLayout parent, int size) {
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        parent.addView(new View(context), horizontal ? dp(size) : 1, horizontal ? 1 : dp(size));
    }

    GradientDrawable shape(int fill, int radius, boolean stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setCornerRadius(dp(radius));
        drawable.setColor(fill);
        if (stroke) drawable.setStroke(dp(1), LINE);
        return drawable;
    }

    TextView label(String value, int size, int foreground, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(foreground);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    TextView button(String value, int background, int foreground, Runnable click) {
        TextView view = label(value, 15, foreground, true);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(48));
        pad(view, 14, 7);
        view.setBackground(buttonBackground(background));
        view.setFocusable(true);
        view.setOnClickListener(v -> click.run());
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return view;
    }

    private RippleDrawable buttonBackground(int background) {
        return new RippleDrawable(ColorStateList.valueOf(0x22658070),
                shape(background, 12, background == CARD), shape(CARD, 12, false));
    }

    LinearLayout card(int color) {
        LinearLayout view = stack();
        pad(view, 18, 18);
        view.setBackground(shape(color, 18, color == CARD));
        return view;
    }
}
