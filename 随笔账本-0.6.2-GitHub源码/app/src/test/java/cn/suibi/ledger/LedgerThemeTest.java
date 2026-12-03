package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.text.Layout;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;

import java.util.ArrayList;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w360dp-h800dp")
public class LedgerThemeTest {
    @Test public void ledgerAndStatsUseClassicColorsAndBackupRemainsAvailableInSettings() {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context)) {
            store.addManual(3566, "餐饮", "午饭", System.currentTimeMillis());
        }
        try (ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = window.get();
            View root = layout(activity, 360);
            TypedValue accent = new TypedValue();
            assertTrue(activity.getTheme().resolveAttribute(android.R.attr.colorAccent, accent, true));
            assertEquals(0xff20654e, accent.data);
            View monthCard = (View) text(root, "本月净支出", false).getParent();
            assertNotNull(text(monthCard, "¥ 35.66", false));
            TextView ledger = text(root, "账本", false);
            assertTrue(ledger.isSelected());
            assertEquals(0xff124f3c, ledger.getCurrentTextColor());
            for (Drawable drawable : ledger.getCompoundDrawablesRelative()) assertNull(drawable);

            assertTrue(text(root, "预算和统计", true).performClick());
            assertNotNull(text(root, "今天还能花多少", false));
            assertTrue(text(root, "月", true).performClick());
            TextView balance = text(root, "-35.66 元", false);
            assertEquals(0xff124f3c, balance.getCurrentTextColor());

            assertTrue(text(root, "账本", true).performClick());
            assertTrue(text(root, "记账设置", true).performClick());
            AlertDialog settings = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(settings.isShowing());
            View options = settings.getWindow().getDecorView();
            ArrayList<View> theme = new ArrayList<>();
            options.findViewsWithText(theme, "主题", View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertTrue("经典版设置中出现了主题选择入口", theme.isEmpty());
            assertTrue(text(options, "备份与恢复", true).performClick());
            assertEquals(BackupActivity.class.getName(),
                    shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h800dp")
    public void classicMonthCardShowsTheEntireNetExpenseAtLargeFont() {
        Context context = RuntimeEnvironment.getApplication();
        RuntimeEnvironment.setFontScale(1.5f);
        try (Store store = new Store(context)) {
            store.addManual(Long.MAX_VALUE, "其他", "大额支出", System.currentTimeMillis());
        }
        try (ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class).setup()) {
            View root = layout(window.get(), 320);
            View monthCard = (View) text(root, "本月净支出", false).getParent();
            TextView amount = text(monthCard, "¥ 92,233,720,368,547,758.07", false);
            Layout layout = amount.getLayout();
            assertNotNull(layout);
            int last = layout.getLineCount() - 1;
            assertEquals(amount.length(), layout.getLineEnd(last));
            assertEquals(0, layout.getEllipsisCount(last));
            assertTrue(layout.getHeight() <= amount.getHeight());
        }
    }

    private static View layout(Activity activity, int dpWidth) {
        View decor = activity.getWindow().getDecorView();
        float density = activity.getResources().getDisplayMetrics().density;
        int width = Math.round(dpWidth * density);
        int height = Math.round(800 * density);
        shadowOf(Looper.getMainLooper()).idle();
        decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, width, height);
        return activity.findViewById(android.R.id.content);
    }

    private static TextView text(View root, String label, boolean clickable) {
        ArrayList<View> found = new ArrayList<>();
        root.findViewsWithText(found, label, View.FIND_VIEWS_WITH_TEXT);
        for (View view : found) {
            if (view instanceof TextView && label.contentEquals(((TextView) view).getText())
                    && (!clickable || view.isClickable())) return (TextView) view;
        }
        throw new AssertionError("Missing control or text: " + label);
    }
}
