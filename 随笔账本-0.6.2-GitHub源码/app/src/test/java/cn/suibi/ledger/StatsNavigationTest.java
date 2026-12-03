package cn.suibi.ledger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w360dp-h800dp")
public class StatsNavigationTest {
    @Test public void opensIntegratedTabWithRealBudgetAndDailyBalanceAfterEditingIncome() {
        Context context = RuntimeEnvironment.getApplication();
        YearMonth month = YearMonth.now();
        try (Store store = new Store(context);
             ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = home.get();
            BudgetPlan.setTotal(store, month, 100_000);
            BudgetPlan.saveCategory(store, month, null, "通勤", 12_000);
            long now = System.currentTimeMillis();
            store.addManual(10_000, "通勤", "火车票", now);
            store.addManual(2_000, "通勤", "部分退票", now, true);
            button(activity, "＋  记一笔").performClick();
            button(activity, "收入").performClick();
            input(activity, "收入金额，单位元").setText("300");
            button(activity, "工资").performClick();
            input(activity, "收入备注").setText("工资，补发");
            home.recreate();
            activity = home.get();
            button(activity, "保存记录").performClick();
            List<Store.Entry> entries = store.month(month.getYear(), month.getMonthValue());
            Store.Entry incoming = entries.stream().filter(e -> e.income).findFirst().get();
            assertEquals("工资", QuickNotes.label(store, incoming.quickNoteId));
            assertEquals("工资，补发", incoming.note);
            TextView statsTab = button(activity, "预算和统计");
            ViewGroup bar = (ViewGroup) statsTab.getParent();
            statsTab.performClick();
            assertNull(shadowOf(activity).getNextStartedActivity());
            assertTrue(statsTab.isSelected());
            assertSame(bar, button(activity, "账本").getParent());
            assertNotNull(text(activity, "8%"));
            assertNotNull(text(activity, "+220.00"));
            assertNotNull(text(activity, "已用 ¥80.00 ／ 预算 ¥120.00"));
            button(activity, "月").performClick();
            button(activity, "账本").performClick();
            assertSame(statsTab, button(activity, "预算和统计"));
            statsTab.performClick();
            assertTrue(button(activity, "月").isSelected());
            home.recreate();
            activity = home.get();
            assertTrue(button(activity, "月").isSelected());
            assertNotNull(text(activity, "本月结余"));
            assertNotNull(text(activity, "+220.00 元"));
            activity.onBackPressed();
            assertFalse(activity.isFinishing());
            assertNotNull(button(activity, "＋  记一笔"));
        }
    }

    @Test public void notificationEditorReturnsToStatisticsAndMonthlyReportSelectsItsLedgerMonth() {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context);
             ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = window.get();
            button(activity, "预算和统计").performClick();
            button(activity, "周").performClick();
            long id = store.capture("支付宝", "incoming-from-statistics", 1860, System.currentTimeMillis());
            window.newIntent(new Intent(context, MainActivity.class).putExtra("entryId", id));
            assertEquals("18.60", input(activity, "支出金额，单位元").getText().toString());
            window.recreate();
            activity = window.get();
            input(activity, "用途备注").setText("文具");
            button(activity, "保存记录").performClick();
            assertEquals("文具", store.get(id).note);
            assertTrue(button(activity, "周").isSelected());
            window.newIntent(new Intent(context, MainActivity.class)
                    .putExtra("reportYear", 2025).putExtra("reportMonth", 8));
            layout(activity);
            assertNotNull(text(activity, "2025年8月"));
            assertNotNull(button(activity, "＋  记一笔"));
        }
    }

    @Test public void bothTabScrollPositionsSurviveSwitchesAndActivityRecreation() {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context)) {
            for (int i = 0; i < 70; i++) store.addManual(1000, "餐饮", "记录" + i, System.currentTimeMillis());
            try (ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class).setup()) {
                MainActivity activity = window.get();
                layout(activity);
                ListView entries = visibleView(activity.findViewById(android.R.id.content), ListView.class);
                entries.setSelectionFromTop(12, -8);
                layout(activity);
                int first = entries.getFirstVisiblePosition();
                int top = entries.getChildAt(0).getTop();
                assertTrue(first > 0);
                button(activity, "预算和统计").performClick();
                layout(activity);
                ScrollView statistics = visibleView(activity.findViewById(android.R.id.content), ScrollView.class);
                statistics.scrollTo(0, 125);
                int y = statistics.getScrollY();
                assertTrue(y > 0);
                button(activity, "账本").performClick();
                layout(activity);
                assertEquals(first, entries.getFirstVisiblePosition());
                button(activity, "预算和统计").performClick();
                layout(activity);
                assertEquals(y, statistics.getScrollY());
                window.recreate();
                activity = window.get();
                layout(activity);
                assertEquals(y, visibleView(activity.findViewById(android.R.id.content), ScrollView.class).getScrollY());
                button(activity, "账本").performClick();
                layout(activity);
                entries = visibleView(activity.findViewById(android.R.id.content), ListView.class);
                assertEquals(first, entries.getFirstVisiblePosition());
                assertEquals(top, entries.getChildAt(0).getTop());
            }
        }
    }

    @Test public void jumpingToAShortMonthOverviewAlignsItsHeadingWithTheViewportTop() {
        try (ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = window.get();
            button(activity, "预算和统计").performClick();
            button(activity, "月").performClick();
            layout(activity);
            ScrollView scroll = visibleView(activity.findViewById(android.R.id.content), ScrollView.class);
            View section = button(activity, "月");
            while (section.getParent() != scroll.getChildAt(0)) section = (View) section.getParent();
            assertTrue(section.getTop() > 0);
            assertEquals(scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom(),
                    section.getMinimumHeight());
            assertTrue(button(activity, "看收支统计 ↓").performClick());
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
            scroll.computeScroll();
            assertEquals(section.getTop(), scroll.getScrollY());
            assertNotNull(button(activity, "看预算 ↑"));
        }
    }

    private static void layout(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        int width = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY);
        shadowOf(Looper.getMainLooper()).idle();
        decor.measure(width, height);
        decor.layout(0, 0, 360, 800);
    }

    private static <T extends View> T visibleView(View view, Class<T> type) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T result = visibleView(group.getChildAt(i), type);
                if (result != null) return result;
            }
        }
        return null;
    }

    @Test public void replacingPickedTextDropsItsLinkButKeepsCustomCategoryInTheSavedEntry() {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context);
             ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            QuickNotes.save(store.getWritableDatabase(), QuickNotes.EXPENSE, 0, "坐地铁", "通勤");
            MainActivity activity = home.get();
            button(activity, "＋  记一笔").performClick();
            button(activity, "坐地铁").performClick();
            input(activity, "支出金额，单位元").setText("4");
            input(activity, "用途备注").setText("末班公交");
            button(activity, "保存记录").performClick();
            YearMonth month = YearMonth.now();
            Store.Entry saved = store.month(month.getYear(), month.getMonthValue()).get(0);
            assertEquals(0, saved.quickNoteId);
            assertEquals("通勤", saved.category);
        }
    }

    private static TextView text(Activity activity, String label) {
        ArrayList<View> found = new ArrayList<>();
        activity.findViewById(android.R.id.content).findViewsWithText(found, label, View.FIND_VIEWS_WITH_TEXT);
        for (View v : found) {
            if (v instanceof TextView && label.contentEquals(((TextView) v).getText())) return (TextView) v;
        }
        throw new AssertionError("Missing text " + label);
    }

    private static TextView button(Activity activity, String label) {
        TextView view = text(activity, label);
        assertTrue(label, view.isClickable());
        return view;
    }

    private static EditText input(Activity activity, String label) {
        ArrayList<View> found = new ArrayList<>();
        activity.findViewById(android.R.id.content).findViewsWithText(found, label,
                View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return (EditText) found.stream().filter(v -> v instanceof EditText).findFirst().get();
    }
}
