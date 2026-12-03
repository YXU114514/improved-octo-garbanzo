package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;

import static cn.suibi.ledger.LedgerViews.*;

final class PeriodStats {
    private enum Mode { DAY, WEEK, MONTH }
    private static final int PAGE_SIZE = 15;
    private static final String[] WEEKDAYS = {"一", "二", "三", "四", "五", "六", "日"};
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy年M月", Locale.CHINA);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA);
    private static final DateTimeFormatter FULL_DAY = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA);
    private final Activity activity;
    private final LedgerViews ui;
    private final Store store;
    private final Runnable refresh;
    private Mode mode;
    private LocalDate selected;
    private int detailLimit;

    PeriodStats(Activity activity, Store store, Bundle savedState, Runnable refresh) {
        this.activity = activity;
        this.ui = new LedgerViews(activity);
        this.store = store;
        this.refresh = refresh;
        LocalDate today = LocalDate.now();
        mode = savedState == null ? Mode.DAY : Mode.valueOf(savedState.getString("period.mode", Mode.DAY.name()));
        selected = savedState == null ? today :
                LocalDate.ofEpochDay(savedState.getLong("period.date", today.toEpochDay()));
        detailLimit = savedState == null ? PAGE_SIZE : savedState.getInt("period.rows", PAGE_SIZE);
    }

    void save(Bundle out) {
        out.putString("period.mode", mode.name());
        out.putLong("period.date", selected.toEpochDay());
        out.putInt("period.rows", detailLimit);
    }

    void render(LinearLayout parent) {
        LinearLayout section = ui.card(CARD);
        parent.addView(section);
        section.addView(ui.label("账本统计", 20, INK, true));
        ui.gap(section, 10);
        LinearLayout tabs = ui.row();
        addTab(tabs, Mode.DAY, "日");
        addTab(tabs, Mode.WEEK, "周");
        addTab(tabs, Mode.MONTH, "月");
        section.addView(tabs);
        ui.gap(section, 10);
        YearMonth month = YearMonth.from(selected);
        LocalDate today = LocalDate.now();
        addMonthNavigation(section, month, today);
        ZoneId zone = ZoneId.systemDefault();
        List<Store.Entry> entries;
        String title;
        if (mode == Mode.DAY) {
            Map<LocalDate, List<Store.Entry>> byDay = new HashMap<>();
            for (Store.Entry e : store.range(month.atDay(1), month.plusMonths(1).atDay(1))) {
                LocalDate date = Instant.ofEpochMilli(e.timestamp).atZone(zone).toLocalDate();
                byDay.computeIfAbsent(date, unused -> new ArrayList<>()).add(e);
            }
            addCalendar(section, month, today, byDay);
            entries = byDay.getOrDefault(selected, Collections.emptyList());
            title = selected.format(DAY) + "  星期" + WEEKDAYS[selected.getDayOfWeek().getValue() - 1];
        } else if (mode == Mode.WEEK) {
            LocalDate start = monday(selected);
            addWeekChoices(section, month, start);
            entries = store.range(start, start.plusWeeks(1));
            title = weekRange(start);
        } else {
            addMonthChoices(section, month);
            entries = store.range(month.atDay(1), month.plusMonths(1).atDay(1));
            title = month.format(MONTH);
        }
        ui.gap(section, 12);
        section.addView(ui.label(title + (mode == Mode.DAY ? " · 明细" : " · 概览"), 17, INK, true));
        if (entries.isEmpty()) {
            ui.gap(section, 8);
            section.addView(ui.label("本时段暂无记录", 15, MUTED, false));
            return;
        }
        MonthTotals totals = MonthTotals.of(entries);
        if (mode != Mode.DAY) {
            addOverview(section, totals, entries.size());
            return;
        }
        addDayTotals(section, totals);
        int end = Math.min(detailLimit, entries.size());
        for (int i = 0; i < end; ++i) addEntry(section, entries.get(i), zone);
        if (end < entries.size()) {
            ui.gap(section, 8);
            section.addView(ui.button("查看更多（还有 " + (entries.size() - end) + " 笔）", PALE, FOREST, () -> {
                detailLimit = end + Math.min(PAGE_SIZE, entries.size() - end);
                refresh.run();
            }));
        }
    }

    private void addTab(LinearLayout row, Mode next, String title) {
        if (row.getChildCount() > 0) ui.gap(row, 5);
        boolean active = next == mode;
        TextView tab = ui.button(title, active ? FOREST : PAPER, active ? CARD : MUTED, () -> {
            if (next == mode) return;
            mode = next;
            detailLimit = PAGE_SIZE;
            refresh.run();
        });
        tab.setContentDescription("按" + title + "查看账本");
        tab.setSelected(active);
        row.addView(tab, ui.weight());
    }

    private void select(LocalDate date) {
        selected = date;
        detailLimit = PAGE_SIZE;
        refresh.run();
    }

    private static LocalDate monday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private void addMonthNavigation(LinearLayout section, YearMonth month, LocalDate today) {
        LinearLayout row = ui.row();
        addMonthArrow(row, month, -1);
        TextView choose = ui.button(month.format(MONTH) + " ▾", CARD, INK, () -> chooseMonth(month));
        choose.setContentDescription("选择统计年月，当前为" + month.format(MONTH));
        row.addView(choose, ui.weight());
        addMonthArrow(row, month, 1);
        section.addView(row);
        String current = mode == Mode.DAY ? "回到今天" : mode == Mode.WEEK ? "回到本周" : "回到本月";
        TextView reset = ui.button(current, PAPER, FOREST, () -> select(today));
        boolean onCurrent = month.equals(YearMonth.from(today))
                && (mode == Mode.MONTH || (mode == Mode.WEEK ? monday(selected).equals(monday(today)) : selected.equals(today)));
        reset.setEnabled(!onCurrent);
        reset.setAlpha(onCurrent ? 0.6f : 1f);
        LinearLayout resetRow = ui.row();
        resetRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (mode == Mode.DAY) resetRow.addView(ui.label("每日收支结余（元）", 13, MUTED, false), ui.weight());
        resetRow.addView(reset);
        section.addView(resetRow);
    }

    private void addMonthArrow(LinearLayout row, YearMonth month, int delta) {
        TextView arrow = ui.button(delta < 0 ? "‹" : "›", CARD, FOREST,
                () -> changeMonth(month.plusMonths(delta)));
        arrow.setTextSize(24);
        arrow.setContentDescription(delta < 0 ? "上一个统计月" : "下一个统计月");
        arrow.setEnabled(delta < 0 ? !month.equals(YearMonth.of(1, 1)) : !month.equals(YearMonth.of(9999, 12)));
        row.addView(arrow, ui.dp(48), WRAP);
    }

    private void changeMonth(YearMonth newMonth) {
        if (mode == Mode.WEEK) {
            int index = weekIndex(YearMonth.from(selected), monday(selected));
            select(weekSelection(newMonth, Math.min(index, weekCount(newMonth) - 1)));
        } else {
            select(newMonth.atDay(Math.min(selected.getDayOfMonth(), newMonth.lengthOfMonth())));
        }
    }

    private void chooseMonth(YearMonth month) {
        LinearLayout picks = ui.row();
        picks.setGravity(Gravity.CENTER);
        NumberPicker year = picker(1, 9999, month.getYear(), "年份");
        NumberPicker number = picker(1, 12, month.getMonthValue(), "月份");
        picks.addView(year);
        picks.addView(ui.label("年", 16, MUTED, false));
        ui.gap(picks, 12);
        picks.addView(number);
        picks.addView(ui.label("月", 16, MUTED, false));
        new AlertDialog.Builder(activity).setTitle("选择统计年月").setView(picks)
                .setNegativeButton("取消", null).setPositiveButton("确定", (dialog, which) -> {
                    year.clearFocus();
                    number.clearFocus();
                    changeMonth(YearMonth.of(year.getValue(), number.getValue()));
                }).show();
    }

    private NumberPicker picker(int min, int max, int value, String description) {
        NumberPicker picker = new NumberPicker(activity);
        picker.setMinValue(min);
        picker.setMaxValue(max);
        picker.setValue(value);
        picker.setWrapSelectorWheel(false);
        picker.setContentDescription(description);
        return picker;
    }

    private void addCalendar(LinearLayout parent, YearMonth month, LocalDate today,
                             Map<LocalDate, List<Store.Entry>> byDay) {
        LinearLayout weekdays = ui.row();
        for (String day : WEEKDAYS) {
            TextView name = ui.label(day, 13, MUTED, true);
            name.setGravity(Gravity.CENTER);
            weekdays.addView(name, ui.weight());
        }
        parent.addView(weekdays);
        LocalDate start = monday(month.atDay(1));
        for (int week = 0; week < weekCount(month); ++week) {
            LinearLayout row = ui.row();
            for (int column = 0; column < 7; ++column) {
                LocalDate date = start.plusDays(week * 7L + column);
                if (YearMonth.from(date).equals(month)) {
                    List<Store.Entry> day = byDay.get(date);
                    BigDecimal balance = day == null ? null : MonthTotals.of(day).balance;
                    row.addView(dayCell(date, today, balance), ui.weight());
                } else {
                    row.addView(new View(activity), ui.weight());
                }
            }
            parent.addView(row);
        }
    }

    private LinearLayout dayCell(LocalDate date, LocalDate today, BigDecimal balance) {
        boolean chosen = date.equals(selected);
        LinearLayout cell = ui.stack();
        cell.setMinimumHeight(ui.dp(52));
        cell.setGravity(Gravity.CENTER);
        if (chosen) cell.setBackground(ui.shape(FOREST, 9, false));
        else if (date.equals(today)) cell.setBackground(ui.shape(PALE, 9, false));
        TextView day = ui.label(Integer.toString(date.getDayOfMonth()), 16, chosen ? CARD : INK, true);
        day.setGravity(Gravity.CENTER);
        cell.addView(day, MATCH, WRAP);
        String shortValue = balance == null ? "—" : calendarAmount(balance);
        int valueColor = chosen ? CARD : balance == null ? MUTED : FOREST;
        TextView value = ui.label(shortValue, 11, valueColor, false);
        value.setGravity(Gravity.CENTER);
        value.setMaxLines(1);
        value.setHorizontallyScrolling(false);
        value.setAutoSizeTextTypeUniformWithConfiguration(8, 11, 1, TypedValue.COMPLEX_UNIT_SP);
        value.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(value, MATCH, ui.dp(18));
        cell.setContentDescription(date.format(FULL_DAY) + (date.equals(today) ? "，今天" : "")
                + (balance == null ? "，无记录" : "，当日结余 " + signed(balance) + " 元"));
        cell.setSelected(chosen);
        cell.setFocusable(true);
        cell.setOnClickListener(v -> select(date));
        return cell;
    }

    private String calendarAmount(BigDecimal balance) {
        BigDecimal magnitude = balance.abs();
        if (magnitude.compareTo(BigDecimal.valueOf(10_000)) < 0) return signed(balance);
        int power = magnitude.compareTo(BigDecimal.valueOf(100_000_000)) >= 0 ? 8 : 4;
        BigDecimal scaled = balance.movePointLeft(power).setScale(1, RoundingMode.HALF_UP);
        return (scaled.signum() > 0 ? "+" : "") + scaled.stripTrailingZeros().toPlainString() + (power == 8 ? "亿" : "万");
    }

    private static String signed(BigDecimal amount) {
        return (amount.signum() > 0 ? "+" : "") + amount.setScale(2).toPlainString();
    }

    private static int weekIndex(YearMonth month, LocalDate weekStart) {
        return (int) ((weekStart.toEpochDay() - monday(month.atDay(1)).toEpochDay()) / 7);
    }

    private static int weekCount(YearMonth month) {
        return weekIndex(month, monday(month.atEndOfMonth())) + 1;
    }

    private static LocalDate weekSelection(YearMonth month, int index) {
        LocalDate start = monday(month.atDay(1)).plusWeeks(index);
        return start.isBefore(month.atDay(1)) ? month.atDay(1) : start;
    }

    private static String weekRange(LocalDate start) {
        LocalDate end = start.plusDays(6);
        DateTimeFormatter format = start.getYear() == end.getYear() ? DAY : FULL_DAY;
        return start.format(format) + " 至 " + end.format(format);
    }

    private void addWeekChoices(LinearLayout section, YearMonth month, LocalDate start) {
        String[] labels = new String[weekCount(month)];
        for (int i = 0; i < labels.length; i++) labels[i] = "第" + (i + 1) + "周";
        addChoices(section, labels, weekIndex(month, start), index -> select(weekSelection(month, index)));
    }

    private void addMonthChoices(LinearLayout section, YearMonth month) {
        int first = month.getMonthValue() <= 6 ? 1 : 7;
        String[] labels = new String[6];
        for (int i = 0; i < labels.length; i++) labels[i] = (first + i) + "月";
        addChoices(section, labels, month.getMonthValue() - first,
                index -> changeMonth(YearMonth.of(month.getYear(), first + index)));
    }

    private void addChoices(LinearLayout section, String[] labels, int selectedIndex, IntConsumer choose) {
        HorizontalScrollView strip = new HorizontalScrollView(activity);
        strip.setHorizontalScrollBarEnabled(false);
        LinearLayout choices = ui.row();
        strip.addView(choices);
        for (int i = 0; i < labels.length; i++) {
            boolean active = i == selectedIndex;
            int index = i;
            TextView button = ui.button(labels[i], active ? PALE : PAPER, active ? FOREST : MUTED,
                    () -> { if (!active) choose.accept(index); });
            button.setSelected(active);
            button.setMinWidth(ui.dp(48));
            ui.pad(button, 9, 6);
            if (i > 0) ui.gap(choices, 4);
            choices.addView(button);
            if (active) {
                strip.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    if (right - left != oldRight - oldLeft) {
                        strip.scrollTo(button.getLeft() - (strip.getWidth() - button.getWidth()) / 2, 0);
                    }
                });
            }
        }
        section.addView(strip, MATCH, WRAP);
    }

    private void addOverview(LinearLayout parent, MonthTotals totals, int count) {
        ui.gap(parent, 8);
        LinearLayout summary = ui.stack();
        summary.setBackground(ui.shape(PALE, 12, false));
        ui.pad(summary, 14, 12);
        TextView title = ui.label(mode == Mode.WEEK ? "本周结余" : "本月结余", 15, INK, true);
        TextView records = ui.label(count + " 笔记录", 13, MUTED, false);
        TextView balance = ui.label(signed(totals.balance) + " 元", 28, FOREST, true);
        LinearLayout heading = ui.row();
        heading.addView(title, ui.weight());
        heading.addView(records);
        summary.addView(heading);
        summary.addView(balance);
        ui.gap(summary, 8);
        addOverviewAmount(summary, "收入", totals.income);
        addOverviewAmount(summary, "支出", totals.spent);
        addOverviewAmount(summary, "到账退款", totals.refunded);
        parent.addView(summary);
    }

    private void addOverviewAmount(LinearLayout parent, String label, BigDecimal amount) {
        LinearLayout line = ui.row();
        ui.pad(line, 0, 2);
        line.addView(ui.label(label, 15, MUTED, false));
        TextView value = ui.label("¥ " + amount.toPlainString(), 16, INK, true);
        value.setGravity(Gravity.END);
        line.addView(value, ui.weight());
        parent.addView(line);
    }

    private void addDayTotals(LinearLayout parent, MonthTotals totals) {
        ui.gap(parent, 8);
        LinearLayout summary = ui.stack();
        summary.setBackground(ui.shape(PALE, 12, false));
        ui.pad(summary, 12, 10);
        summary.addView(ui.label("收支结余   " + signed(totals.balance) + " 元", 18, FOREST, true));
        summary.addView(ui.label("收入 ¥" + totals.income.toPlainString() + "    支出 ¥" + totals.spent.toPlainString()
                + "    到账退款 ¥" + totals.refunded.toPlainString(), 14, MUTED, false));
        parent.addView(summary);
    }

    private void addEntry(LinearLayout parent, Store.Entry entry, ZoneId zone) {
        java.time.ZonedDateTime date = Instant.ofEpochMilli(entry.timestamp).atZone(zone);
        String kind = entry.refund ? "退款" : entry.income ? "收入" : "支出";
        String amount = (entry.refund || entry.income ? "+¥" : "-¥") + BigDecimal.valueOf(entry.cents, 2).toPlainString();
        LinearLayout row = ui.stack();
        ui.pad(row, 0, 10);
        row.addView(ui.label(kind + "  " + amount, 16, entry.income || entry.refund ? FOREST : INK, true));
        String caption = date.format(TIME) + "  ·  " + entry.source;
        if (!entry.category.isEmpty()) caption += "  ·  " + entry.category;
        row.addView(ui.label(caption, 13, MUTED, false));
        if (!entry.note.isEmpty()) row.addView(ui.label(entry.note, 15, INK, false));
        parent.addView(row);
        View divider = new View(activity);
        divider.setBackground(ui.shape(LINE, 0, false));
        parent.addView(divider, MATCH, ui.dp(1));
    }
}
