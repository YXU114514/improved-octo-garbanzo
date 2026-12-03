package cn.suibi.ledger;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.YearMonth;

import static cn.suibi.ledger.LedgerViews.*;

final class StatsPage {
    final LinearLayout view;
    private final Activity activity;
    private final Store store;
    private final LedgerViews ui;
    private YearMonth budgetMonth;
    private final ScrollView scroll;
    private final LinearLayout budget, periods;
    private final PeriodStats stats;
    private int restoredScroll;

    StatsPage(Activity activity, Store store, LedgerViews ui, Bundle state) {
        this.activity = activity;
        this.store = store;
        this.ui = ui;
        budgetMonth = state == null ? YearMonth.now() : YearMonth.parse(state.getString("budgetMonth"));
        stats = new PeriodStats(activity, store, state, this::refreshPeriods);
        view = ui.stack();
        view.setFocusableInTouchMode(true);
        LinearLayout heading = ui.row();
        ui.pad(heading, 16, 4);
        heading.addView(ui.label("预算和统计", 22, INK, true), ui.weight());
        view.addView(heading);
        periods = ui.stack();
        scroll = new ScrollView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
                    // A short period summary should still have enough room below its heading
                    // for the budget-to-statistics jump to align it with the viewport top.
                    int viewport = Math.max(0, MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom());
                    if (periods.getMinimumHeight() != viewport) periods.setMinimumHeight(viewport);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        LinearLayout body = ui.stack();
        ui.pad(body, 16, 4);
        budget = ui.stack();
        body.addView(budget);
        ui.gap(body, 20);
        body.addView(periods);
        ui.gap(body, 16);
        scroll.addView(body);
        TextView jump = ui.button("看收支统计 ↓", PAPER, FOREST, () -> {
            if (atPeriods()) scroll.smoothScrollTo(0, 0);
            else scroll.smoothScrollTo(0, periods.getTop());
        });
        heading.addView(jump);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            String label = atPeriods() ? "看预算 ↑" : "看收支统计 ↓";
            if (!label.contentEquals(jump.getText())) jump.setText(label);
        });
        view.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        restoredScroll = state == null ? 0 : state.getInt("scroll");
        if (restoredScroll != 0) {
            scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                                     int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (bottom <= top) return;
                    scroll.removeOnLayoutChangeListener(this);
                    scroll.scrollTo(0, restoredScroll);
                    restoredScroll = 0;
                }
            });
        }
        refresh();
    }

    Bundle saveState() {
        Bundle out = new Bundle();
        out.putString("budgetMonth", budgetMonth.toString());
        out.putInt("scroll", restoredScroll == 0 ? scroll.getScrollY() : restoredScroll);
        stats.save(out);
        return out;
    }

    void refresh() {
        refreshBudget();
        refreshPeriods();
    }

    private boolean atPeriods() {
        int maxY = scroll.getChildAt(0).getHeight() - scroll.getHeight();
        int target = Math.min(periods.getTop(), maxY);
        return target > 0 && scroll.getScrollY() >= target - ui.dp(2);
    }

    private void refreshBudget() {
        budget.removeAllViews();
        LinearLayout months = ui.row();
        months.addView(ui.label(budgetMonth.getYear() + "年" + budgetMonth.getMonthValue() + "月", 19, INK, true),
                ui.weight());
        if (!budgetMonth.equals(YearMonth.now())) {
            months.addView(ui.button("回到本月", PAPER, FOREST, () -> selectBudget(YearMonth.now())));
        }
        TextView prev = ui.button("‹", PAPER, FOREST, () -> selectBudget(budgetMonth.minusMonths(1)));
        TextView next = ui.button("›", PAPER, FOREST, () -> selectBudget(budgetMonth.plusMonths(1)));
        prev.setContentDescription("上个月的预算");
        next.setContentDescription("下个月的预算");
        prev.setTextSize(26);
        next.setTextSize(26);
        months.addView(prev, ui.dp(46), WRAP);
        months.addView(next, ui.dp(46), WRAP);
        budget.addView(months);
        BudgetPanel.render(activity, budget, store, budgetMonth, this::refreshBudget);
    }

    private void selectBudget(YearMonth month) {
        budgetMonth = month;
        refreshBudget();
    }

    private void refreshPeriods() {
        periods.removeAllViews();
        stats.render(periods);
    }
}
