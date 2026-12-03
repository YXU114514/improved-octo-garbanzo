package cn.suibi.ledger;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PeriodStatsTest {
    private ActivityController<Activity> window;
    private Activity activity;
    private Store store;
    private LinearLayout root;
    private PeriodStats stats;

    @Before public void setUp() {
        window = Robolectric.buildActivity(Activity.class).setup();
        activity = window.get();
        store = new Store(activity);
        root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        activity.setContentView(root);
    }

    @After public void close() {
        store.close();
        window.close();
    }

    private void draw() {
        root.removeAllViews();
        stats.render(root);
    }

    private void open(String mode, String day) {
        Bundle state = new Bundle();
        state.putString("period.mode", mode);
        state.putLong("period.date", LocalDate.parse(day).toEpochDay());
        stats = new PeriodStats(activity, store, state, this::draw);
        draw();
    }

    private void book(String day, long cents, boolean income, boolean refund, String note) {
        long time = LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        store.addManual(cents, "", note, time, refund, income, 0);
    }

    private ArrayList<View> matches(String text, int flags) {
        ArrayList<View> matches = new ArrayList<>();
        root.findViewsWithText(matches, text, flags);
        return matches;
    }

    private boolean has(String text) { return !matches(text, View.FIND_VIEWS_WITH_TEXT).isEmpty(); }

    private void tapDescription(String description) {
        ArrayList<View> matches = matches(description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        assertEquals(description, 1, matches.size());
        assertTrue(matches.get(0).performClick());
    }

    private TextView option(String text) {
        for (View view : matches(text, View.FIND_VIEWS_WITH_TEXT)) {
            if (view instanceof TextView && ((TextView) view).getText().toString().equals(text) && view.isClickable())
                return (TextView) view;
        }
        throw new AssertionError("Missing option: " + text);
    }

    private void assertOverviewAmount(String label, String amount) {
        for (View match : matches(label, View.FIND_VIEWS_WITH_TEXT)) {
            if (match instanceof TextView && label.contentEquals(((TextView) match).getText())) {
                LinearLayout row = (LinearLayout) match.getParent();
                assertEquals("¥ " + amount, ((TextView) row.getChildAt(1)).getText().toString());
                return;
            }
        }
        fail("Missing overview amount: " + label);
    }

    @Test public void dailyCalendarDistinguishesZeroFromEmptyAndRestoresSelectedDay() {
        book("2026-01-02", 1000, false, false, "买菜");
        book("2026-01-02", 500, true, false, "工资");
        book("2026-01-02", 500, false, true, "退差价");
        open("DAY", "2026-01-01");
        assertTrue(has("本时段暂无记录"));
        assertEquals(30, matches("—", View.FIND_VIEWS_WITH_TEXT).size());
        assertEquals(1, matches("2026年1月1日，无记录", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION).size());
        tapDescription("2026年1月2日，当日结余 0.00 元");
        assertTrue(has("收支结余   0.00 元"));
        assertTrue(has("支出  -¥10.00"));
        assertTrue(has("收入  +¥5.00"));
        assertTrue(has("退款  +¥5.00"));
        Bundle state = new Bundle();
        stats.save(state);
        stats = new PeriodStats(activity, store, state, this::draw);
        draw();
        assertTrue(has("退差价"));
        assertFalse(has("本时段暂无记录"));
    }

    @Test public void weekUsesMondayToSundayAcrossYearAndOffersSixthWeekWhenNeeded() {
        book("2025-12-28", 100, false, false, "范围外上周日");
        book("2025-12-29", 200, true, false, "跨年周一");
        book("2026-01-04", 300, false, true, "跨年周日");
        book("2026-01-05", 400, false, false, "范围外下周一");
        open("WEEK", "2026-01-02");
        assertTrue(has("2025年12月29日 至 2026年1月4日 · 概览"));
        assertTrue(has("本周结余"));
        assertTrue(has("+5.00 元"));
        assertTrue(has("2 笔记录"));
        assertOverviewAmount("收入", "2.00");
        assertOverviewAmount("到账退款", "3.00");
        assertOverviewAmount("支出", "0.00");
        assertFalse(has("跨年周一"));
        assertFalse(has("跨年周日"));
        assertFalse(has("明细"));

        open("WEEK", "2026-03-01");
        assertTrue(option("第1周").isSelected());
        assertTrue(option("第6周").performClick());
        assertTrue(option("第6周").isSelected());
        assertTrue(has("3月30日 至 4月5日"));
        assertTrue(has("本时段暂无记录"));
    }

    @Test public void monthMovesAcrossYearAndCanReturnToCurrentMonth() {
        book("2025-12-31", 700, true, false, "年尾收入");
        book("2026-01-01", 300, false, false, "年初支出");
        open("MONTH", "2026-01-31");
        assertFalse(has("年初支出"));
        assertTrue(has("-3.00 元"));
        assertOverviewAmount("支出", "3.00");
        assertTrue(option("6月").performClick());
        assertTrue(option("6月").isSelected());
        assertTrue(has("2026年6月 · 概览"));
        assertTrue(has("本时段暂无记录"));
        assertTrue(option("1月").performClick());
        tapDescription("上一个统计月");
        assertTrue(has("+7.00 元"));
        assertOverviewAmount("收入", "7.00");
        assertFalse(has("年尾收入"));
        assertFalse(has("年初支出"));
        assertTrue(option("12月").isSelected());
        assertTrue(option("7月").performClick());
        assertTrue(has("2025年7月 · 概览"));
        assertTrue(matches("回到本月", View.FIND_VIEWS_WITH_TEXT).get(0).performClick());
        Bundle state = new Bundle();
        stats.save(state);
        assertEquals(LocalDate.now().toEpochDay(), state.getLong("period.date"));
    }

    @Test public void longPeriodHasOneOverviewWhileDayCanShowEveryEntry() {
        for (int i = 0; i < 18; ++i) book("2026-02-10", 120, false, false, "咖啡小票 " + i);
        open("MONTH", "2026-02-10");
        assertTrue(has("18 笔记录"));
        assertTrue(has("-21.60 元"));
        assertFalse(has("咖啡小票"));
        assertFalse(has("查看更多"));
        tapDescription("按周查看账本");
        assertTrue(has("18 笔记录"));
        assertFalse(has("咖啡小票"));
        assertFalse(has("查看更多"));
        tapDescription("按日查看账本");
        assertEquals(15, matches("咖啡小票", View.FIND_VIEWS_WITH_TEXT).size());
        option("查看更多（还有 3 笔）").performClick();
        assertEquals(18, matches("咖啡小票", View.FIND_VIEWS_WITH_TEXT).size());
    }

    @Test public void emptyDayWeekAndMonthShowTheEmptyStateWithoutAZeroBalance() {
        open("DAY", "2026-03-12");
        for (String name : new String[]{"日", "周", "月"}) {
            tapDescription("按" + name + "查看账本");
            TextView tab = option(name);
            assertTrue(tab.isSelected());
            for (android.graphics.drawable.Drawable icon : tab.getCompoundDrawablesRelative()) assertNull(icon);
            assertTrue(has("本时段暂无记录"));
            assertFalse(has("0.00 元"));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void largeBalanceAndExpenseRemainReadableOnNarrowClassicOverview() {
        RuntimeEnvironment.setFontScale(1.7f);
        book("2026-02-10", Long.MAX_VALUE, false, false, "大额支出");
        open("MONTH", "2026-02-10");
        TextView balance = (TextView) matches("-92233720368547758.07 元", View.FIND_VIEWS_WITH_TEXT).get(0);
        TextView spent = (TextView) matches("¥ 92233720368547758.07", View.FIND_VIEWS_WITH_TEXT).get(0);
        int width = Math.round(320 * activity.getResources().getDisplayMetrics().density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        root.layout(0, 0, width, root.getMeasuredHeight());
        Rect amount = bounds(balance);
        assertEquals(0xff124f3c, balance.getCurrentTextColor());
        assertTrue(amount.width() > width / 2);
        assertTrue(amount.left >= 0 && amount.right <= width);
        assertTrue(bounds(spent).top >= amount.bottom);
        for (TextView text : new TextView[]{balance, spent}) {
            int lastLine = text.getLayout().getLineCount() - 1;
            assertEquals(text.getText().length(), text.getLayout().getLineEnd(lastLine));
            assertEquals(0, text.getLayout().getEllipsisCount(lastLine));
            assertTrue(text.getLayout().getHeight() <= text.getHeight());
        }
    }

    private Rect bounds(View view) {
        Rect rect = new Rect(0, 0, view.getWidth(), view.getHeight());
        root.offsetDescendantRectToMyCoords(view, rect);
        return rect;
    }

}
