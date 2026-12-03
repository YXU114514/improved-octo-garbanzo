package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowAlertDialog;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class BudgetPlanTest {
    private final YearMonth january = YearMonth.of(2027, 1);
    private final YearMonth december = january.minusMonths(1);
    private final long when = january.atDay(5).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();

    @Test public void dailyAllowanceRoundsDownToCentsAcrossMonthLengthsAndRefunds() {
        BudgetPlan plan = new BudgetPlan();
        plan.totalLimit = 10001;
        assertEquals(31, BudgetPlan.daysLeftInMonth(LocalDate.of(2026, 12, 1)));
        assertEquals(BigDecimal.valueOf(344), plan.dailyAvailableCents(LocalDate.of(2028, 2, 1)));
        assertEquals(BigDecimal.valueOf(5000), plan.dailyAvailableCents(LocalDate.of(2028, 2, 28)));
        assertEquals(BigDecimal.valueOf(10001), plan.dailyAvailableCents(LocalDate.of(2028, 2, 29)));
        assertEquals(BigDecimal.valueOf(10001), plan.dailyAvailableCents(LocalDate.of(2027, 2, 28)));
        plan.totalLimit = Long.MAX_VALUE;
        plan.used = BigDecimal.valueOf(Long.MAX_VALUE).negate();
        assertEquals(new BigDecimal("18446744073709551614"), plan.dailyAvailableCents(LocalDate.of(2026, 12, 31)));
        plan.used = new BigDecimal("18446744073709551614");
        assertEquals(BigDecimal.ZERO, plan.dailyAvailableCents(LocalDate.of(2026, 12, 31)));
    }

    @Test public void currentMonthShowsAllowanceForNetExpensesOnlyAndHandlesMissingOrExhaustedBudget() {
        LocalDate today = LocalDate.now();
        YearMonth month = YearMonth.from(today);
        long timestamp = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        try (ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
             Store store = new Store(window.get())) {
            LinearLayout panel = new LinearLayout(window.get());
            panel.setOrientation(LinearLayout.VERTICAL);
            BudgetPlan.saveCategory(store, month, null, "餐饮", 15000);
            store.addManual(503, "餐饮", "午饭", timestamp);
            store.addManual(202, "餐饮", "退款", timestamp, true);
            store.addManual(20000, "工资", "", timestamp, false, true, 0);
            for (YearMonth other : new YearMonth[]{month.minusMonths(1), month.plusMonths(1)}) {
                BudgetPlan.setTotal(store, other, 10000);
                BudgetPanel.render(window.get(), panel, store, other, () -> {});
                assertThrows(AssertionError.class, () -> text(panel, "今天还能花多少"));
                panel.removeAllViews();
            }
            Runnable render = () -> {
                panel.removeAllViews();
                BudgetPanel.render(window.get(), panel, store, month, () -> {});
            };
            render.run();
            assertNotNull(text(panel, "设置总预算后，可查看每天的可用金额。"));
            BudgetPlan.setTotal(store, month, 301 + BudgetPlan.daysLeftInMonth(today) * 987L);
            render.run();
            assertNotNull(text(panel, "¥9.87"));
            BudgetPlan.setTotal(store, month, 301);
            render.run();
            assertNotNull(text(panel, "本月预算已用完。"));
            BudgetPlan.setTotal(store, month, 300);
            render.run();
            assertNotNull(text(panel, "¥0.00"));
            assertNotNull(text(panel, "本月已超支，可用预算为零。"));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void largeDailyAmountUsesClassicGreenAndFitsANarrowScreen() {
        LocalDate today = LocalDate.now();
        YearMonth month = YearMonth.from(today);
        RuntimeEnvironment.setFontScale(1.7f);
        try (ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
             Store store = new Store(window.get())) {
            Activity activity = window.get();
            BudgetPlan.setTotal(store, month, Long.MAX_VALUE);
            LinearLayout panel = new LinearLayout(activity);
            panel.setOrientation(LinearLayout.VERTICAL);
            BudgetPanel.render(activity, panel, store, month, () -> {});
            TextView title = text(panel, "今天还能花多少");
            LinearLayout daily = (LinearLayout) title.getParent();
            TextView amount = (TextView) daily.getChildAt(1);
            int width = new LedgerViews(activity).dp(280);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            panel.layout(0, 0, width, panel.getMeasuredHeight());
            assertTrue(daily.getTop() > 0);
            assertTrue(amount.getTop() >= title.getBottom());
            assertTrue(amount.getHeight() >= amount.getLayout().getHeight());
            int last = amount.getLayout().getLineCount() - 1;
            assertEquals(amount.length(), amount.getLayout().getLineEnd(last));
            assertEquals(0, amount.getLayout().getEllipsisCount(last));
            assertEquals(0xff124f3c, amount.getCurrentTextColor());
        }
    }

    @Test public void monthlyActualsRespectRefundCategoryIgnoreIncomeAndIncludeUnbudgetedExpenses() {
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            BudgetPlan.setTotal(store, january, 12000);
            assertTrue(BudgetPlan.saveCategory(store, january, null, "吃饭", 6000));
            assertTrue(BudgetPlan.saveCategory(store, january, null, "通勤", 3000));
            store.addManual(9200, "吃饭", "", when);
            store.addManual(1000, "吃饭", "", when, true);
            store.addManual(500, "通勤", "", when, true);
            store.addManual(2000, "", "", when);
            store.addManual(30000, "吃饭", "", when, false, true, 0);
            BudgetPlan plan = BudgetPlan.load(store, january);
            assertEquals(12000, plan.totalLimit);
            assertEquals(BigDecimal.valueOf(9000), plan.allocated);
            assertEquals(BigDecimal.valueOf(8200), plan.usedByCategory.get("吃饭"));
            assertEquals(BigDecimal.valueOf(-500), plan.usedByCategory.get("通勤"));
            assertEquals(BigDecimal.valueOf(9700), plan.used);
            assertEquals(BigDecimal.valueOf(2000), plan.usedWithoutLimit);
            assertEquals(BigDecimal.ZERO, BudgetPlan.load(store, december).used);
        }
    }

    @Test public void replacingAndRemovingBudgetsOnlyAffectsTheSelectedMonth() {
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            BudgetPlan.setTotal(store, december, 4000);
            BudgetPlan.setTotal(store, january, 8000);
            assertTrue(BudgetPlan.saveCategory(store, december, null, "吃饭", 1000));
            assertTrue(BudgetPlan.saveCategory(store, january, null, "吃饭", 2000));
            assertTrue(BudgetPlan.saveCategory(store, january, null, "通勤", 3000));
            assertFalse(BudgetPlan.saveCategory(store, january, "吃饭", "通勤", 9999));
            long entry = store.addManual(100, "吃饭", "早饭", when);
            assertTrue(BudgetPlan.saveCategory(store, january, "吃饭", "零食", 2000));
            assertEquals("吃饭", store.get(entry).category);
            assertEquals(BigDecimal.valueOf(100), BudgetPlan.load(store, january).usedWithoutLimit);
            assertTrue(BudgetPlan.categories(store).contains("零食"));
            assertEquals(Long.valueOf(1000), BudgetPlan.load(store, december).limits.get("吃饭"));
            BudgetPlan.remove(store, january, "通勤");
            BudgetPlan.remove(store, january, "");
        }
        try (Store reopened = new Store(RuntimeEnvironment.getApplication())) {
            BudgetPlan januaryPlan = BudgetPlan.load(reopened, january);
            assertEquals(0, januaryPlan.totalLimit);
            assertFalse(januaryPlan.limits.containsKey("通勤"));
            assertEquals(Long.valueOf(2000), januaryPlan.limits.get("零食"));
            assertEquals(4000, BudgetPlan.load(reopened, december).totalLimit);
        }
    }

    @Test public void openingCancellingAndSavingEditorShowsCorrectOverBudgetAmounts() {
        try (ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
             Store store = new Store(window.get())) {
            Activity activity = window.get();
            LinearLayout panel = new LinearLayout(activity);
            panel.setOrientation(LinearLayout.VERTICAL);
            activity.setContentView(panel);
            store.addManual(12500, "餐饮", "", when);
            Runnable refresh = new Runnable() {
                @Override public void run() {
                    panel.removeAllViews();
                    BudgetPanel.render(activity, panel, store, january, this);
                }
            };
            refresh.run();
            assertNotNull(text(panel, "—"));
            text(panel, "设置总预算").performClick();
            AlertDialog draft = ShadowAlertDialog.getLatestAlertDialog();
            input(draft, "预算金额，单位元").setText("80");
            draft.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            assertEquals(0, BudgetPlan.load(store, january).totalLimit);
            text(panel, "设置总预算").performClick();
            AlertDialog editor = ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("", input(editor, "预算金额，单位元").getText().toString());
            input(editor, "预算金额，单位元").setText("100.00");
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals(10000, BudgetPlan.load(store, january).totalLimit);
            assertNotNull(text(panel, "超出预算"));
            assertNotNull(text(panel, "¥25.00"));
            text(panel, "添加分类预算").performClick();
            AlertDialog category = ShadowAlertDialog.getLatestAlertDialog();
            input(category, "预算分类名称").setText("吃饭");
            input(category, "预算金额，单位元").setText("30.50");
            category.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals(Long.valueOf(3050), BudgetPlan.load(store, january).limits.get("吃饭"));
            assertNotNull(text(panel, "待分配预算 ¥69.50"));
        }
    }

    @Test public void extraCategoriesExpandAndCollapseUnderTheFirstThree() {
        try (ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
             Store store = new Store(window.get())) {
            Activity activity = window.get();
            LinearLayout panel = new LinearLayout(activity);
            activity.setContentView(panel);
            for (String name : new String[]{"A", "B", "C", "D", "E"}) {
                BudgetPlan.saveCategory(store, january, null, name, 100);
            }
            BudgetPanel.render(activity, panel, store, january, () -> {});
            assertNotNull(text(panel, "C"));
            assertThrows(AssertionError.class, () -> text(panel, "D"));
            text(panel, "展开其余 2 项预算").performClick();
            assertTrue(text(panel, "D").isShown());
            TextView last = text(panel, "E");
            text(panel, "收起更多预算").performClick();
            assertFalse(last.isShown());
        }
    }

    private static EditText input(AlertDialog dialog, String description) {
        ArrayList<View> result = new ArrayList<>();
        dialog.getWindow().getDecorView().findViewsWithText(result, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        for (View view : result) if (view instanceof EditText) return (EditText) view;
        throw new AssertionError(description);
    }

    private static TextView text(LinearLayout panel, String value) {
        ArrayList<View> result = new ArrayList<>();
        panel.findViewsWithText(result, value, View.FIND_VIEWS_WITH_TEXT);
        for (View view : result) {
            if (view instanceof TextView && value.contentEquals(((TextView) view).getText())) {
                return (TextView) view;
            }
        }
        throw new AssertionError(value);
    }
}
