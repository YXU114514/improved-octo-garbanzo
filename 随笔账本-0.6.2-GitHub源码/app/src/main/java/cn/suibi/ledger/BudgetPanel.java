package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;

import static cn.suibi.ledger.LedgerViews.*;

final class BudgetPanel {
    private static final int EXCEEDED = 0xffa44034;
    private final Activity activity;
    private final LedgerViews ui;
    private final Store store;
    private final YearMonth month;
    private final Runnable refresh;
    private final BudgetPlan plan;
    private final DecimalFormat formatter = new DecimalFormat("#,##0.00",
            DecimalFormatSymbols.getInstance(Locale.CHINA));

    private BudgetPanel(Activity activity, Store store, YearMonth month, Runnable refresh) {
        this.activity = activity;
        this.ui = new LedgerViews(activity);
        this.store = store;
        this.month = month;
        this.refresh = refresh;
        this.plan = BudgetPlan.load(store, month);
    }

    static void render(Activity activity, LinearLayout parent, Store store, YearMonth month, Runnable refresh) {
        new BudgetPanel(activity, store, month, refresh).draw(parent);
    }

    private String money(BigDecimal cents) {
        return "¥" + formatter.format(cents.movePointLeft(2));
    }

    private void draw(LinearLayout parent) {
        LinearLayout summary = ui.card(CARD);
        parent.addView(summary);
        summary.addView(ui.label("月度预算", 18, INK, true));
        ui.gap(summary, 14);
        drawSummary(summary);
        LocalDate today = LocalDate.now();
        if (month.equals(YearMonth.from(today))) {
            ui.gap(summary, 14);
            drawDailyAllowance(summary, today);
        }
        ui.gap(summary, 14);
        summary.addView(ui.button(plan.totalLimit > 0 ? "调整总预算" : "设置总预算", PALE, FOREST,
                () -> edit(true, "", plan.totalLimit)));
        ui.gap(parent, 14);

        LinearLayout categories = ui.card(CARD);
        parent.addView(categories);
        categories.addView(ui.label("分类预算", 18, INK, true));
        if (plan.totalLimit > 0) {
            BigDecimal unallocated = BigDecimal.valueOf(plan.totalLimit).subtract(plan.allocated);
            ui.gap(categories, 4);
            categories.addView(ui.label((unallocated.signum() < 0 ? "分配超出总预算 " : "待分配预算 ")
                    + money(unallocated.abs()), 15, unallocated.signum() < 0 ? EXCEEDED : MUTED, false));
        }
        int shown = 0;
        for (Map.Entry<String, Long> limit : plan.limits.entrySet()) {
            if (shown++ == 3) break;
            drawCategory(categories, limit.getKey(), limit.getValue());
        }
        if (plan.limits.size() > 3) {
            LinearLayout extra = ui.stack();
            categories.addView(extra);
            extra.setVisibility(View.GONE);
            String expand = "展开其余 " + (plan.limits.size() - 3) + " 项预算";
            Button toggle = new Button(activity, null, android.R.attr.borderlessButtonStyle);
            toggle.setText(expand);
            toggle.setTextColor(FOREST);
            toggle.setOnClickListener(v -> {
                boolean opening = extra.getVisibility() != View.VISIBLE;
                if (opening && extra.getChildCount() == 0) {
                    int index = 0;
                    for (Map.Entry<String, Long> limit : plan.limits.entrySet()) {
                        if (index++ >= 3) drawCategory(extra, limit.getKey(), limit.getValue());
                    }
                }
                extra.setVisibility(opening ? View.VISIBLE : View.GONE);
                toggle.setText(opening ? "收起更多预算" : expand);
            });
            categories.addView(toggle);
        }
        ui.gap(categories, 12);
        categories.addView(ui.button("添加分类预算", PALE, FOREST, () -> edit(false, null, 0)));
        if (plan.usedWithoutLimit.signum() != 0) {
            ui.gap(categories, 12);
            categories.addView(ui.label("未设分类预算的净支出  " + money(plan.usedWithoutLimit),
                    14, MUTED, false));
        }
    }

    private void drawSummary(LinearLayout box) {
        BigDecimal total = BigDecimal.valueOf(plan.totalLimit);
        boolean hasBudget = plan.totalLimit > 0;
        BigDecimal remaining = plan.remainingCents();
        boolean over = remaining.signum() < 0;
        boolean compact = activity.getResources().getConfiguration().screenWidthDp < 340
                || activity.getResources().getConfiguration().fontScale > 1.3f;
        LinearLayout layout = compact ? ui.stack() : ui.row();
        box.addView(layout);
        BigDecimal percent = hasBudget ? plan.used.max(BigDecimal.ZERO).movePointRight(2)
                .divide(total, 1, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        String precisePercent = percent.stripTrailingZeros().toPlainString() + "%";
        String ringLabel = percent.compareTo(BigDecimal.valueOf(999)) > 0 ? ">999%" : precisePercent;
        FrameLayout ring = new FrameLayout(activity);
        ring.setContentDescription(hasBudget ? "预算已用 " + precisePercent : "待设置总预算");
        ring.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        ring.addView(new BudgetRing(percent.min(BigDecimal.valueOf(100)).floatValue(),
                over ? EXCEEDED : FOREST), MATCH, MATCH);
        TextView label = ui.label(hasBudget ? ringLabel : "—", 19,
                hasBudget && over ? EXCEEDED : FOREST, true);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine();
        label.setAutoSizeTextTypeUniformWithConfiguration(11, 19, 1, TypedValue.COMPLEX_UNIT_SP);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int inset = ui.dp(11);
        label.setPadding(inset, 0, inset, 0);
        ring.addView(label, MATCH, MATCH);
        layout.addView(ring, ui.dp(94), ui.dp(94));
        ui.gap(layout, 14);
        LinearLayout details = ui.stack();
        if (compact) layout.addView(details, MATCH, WRAP);
        else layout.addView(details, ui.weight());
        if (!hasBudget) {
            details.addView(ui.label("尚未设置本月总预算", 19, INK, true));
            ui.gap(details, 6);
            details.addView(ui.label("本月已用 " + money(plan.used), 15, MUTED, false));
            return;
        }
        details.addView(ui.label(over ? "超出预算" : "剩余预算", 14, over ? EXCEEDED : MUTED, false));
        details.addView(ui.label(money(remaining.abs()), 23, over ? EXCEEDED : INK, true));
        ui.gap(details, 4);
        details.addView(ui.label("已用 " + money(plan.used), 15, INK, false));
        details.addView(ui.label("总额 " + money(total), 15, MUTED, false));
    }

    private void drawDailyAllowance(LinearLayout parent, LocalDate today) {
        LinearLayout daily = ui.stack();
        daily.setBackground(ui.shape(PALE, 12, false));
        ui.pad(daily, 14, 12);
        parent.addView(daily, MATCH, WRAP);
        daily.addView(ui.label("今天还能花多少", 16, INK, true));
        if (plan.totalLimit == 0) {
            ui.gap(daily, 4);
            daily.addView(ui.label("设置总预算后，可查看每天的可用金额。", 14, MUTED, false));
            return;
        }

        int remainingSign = plan.remainingCents().signum();
        daily.addView(ui.label(money(plan.dailyAvailableCents(today)), 24,
                remainingSign < 0 ? EXCEEDED : FOREST, true), MATCH, WRAP);
        String explanation;
        if (remainingSign < 0) explanation = "本月已超支，可用预算为零。";
        else if (remainingSign == 0) explanation = "本月预算已用完。";
        else if (today.getDayOfMonth() == today.lengthOfMonth()) explanation = "今天是本月最后一天。";
        else explanation = "剩余预算按 " + BudgetPlan.daysLeftInMonth(today) + " 天均分（含今天）。";
        daily.addView(ui.label(explanation, 14, MUTED, false));
    }

    private void drawCategory(LinearLayout parent, String name, long cents) {
        BigDecimal limit = BigDecimal.valueOf(cents);
        BigDecimal used = plan.usedByCategory.getOrDefault(name, BigDecimal.ZERO);
        BigDecimal remaining = limit.subtract(used);
        boolean over = remaining.signum() < 0;
        ui.gap(parent, 14);
        LinearLayout top = ui.row();
        parent.addView(top);
        top.addView(ui.label(name, 18, INK, true), ui.weight());
        TextView adjust = ui.button("调整", CARD, FOREST, () -> edit(false, name, cents));
        adjust.setContentDescription("调整" + name + "预算");
        top.addView(adjust);
        parent.addView(ui.label("已用 " + money(used) + " ／ 预算 " + money(limit), 15, MUTED, false));
        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgress(used.max(BigDecimal.ZERO).min(limit).multiply(BigDecimal.valueOf(1000))
                .divide(limit, 0, RoundingMode.HALF_UP).intValue());
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(over ? EXCEEDED : FOREST));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(LINE));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(progress, MATCH, ui.dp(10));
        parent.addView(ui.label((over ? "超出 " : "剩余 ") + money(remaining.abs()),
                14, over ? EXCEEDED : FOREST, false));
    }

    private void edit(boolean total, String original, long previous) {
        LinearLayout form = ui.stack();
        ui.pad(form, 22, 10);
        AutoCompleteTextView name = new AutoCompleteTextView(activity);
        if (!total) {
            form.addView(ui.label("预算分类", 14, MUTED, true));
            name.setContentDescription("预算分类名称");
            name.setHint("选择或输入分类，例如通勤");
            name.setSingleLine(true);
            name.setText(original == null ? "" : original);
            LinkedHashSet<String> choices = new LinkedHashSet<>(
                    Arrays.asList("餐饮", "购物", "交通", "居家", "娱乐", "其他"));
            choices.addAll(plan.usedByCategory.keySet());
            choices.addAll(BudgetPlan.categories(store));
            name.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_dropdown_item_1line,
                    choices.toArray(new String[0])));
            form.addView(name);
            form.addView(ui.button("选择已有分类", PALE, FOREST, () -> {
                String[] options = choices.toArray(new String[0]);
                new AlertDialog.Builder(activity).setTitle("选择预算分类")
                        .setItems(options, (dialog, which) -> name.setText(options[which], false)).show();
            }));
            if (original != null) {
                ui.gap(form, 6);
                form.addView(ui.label("更换分类后，原分类本月的支出归入未设预算部分。", 13, MUTED, false));
            }
            ui.gap(form, 12);
        }
        form.addView(ui.label("预算金额（元）", 14, MUTED, true));
        EditText amount = new EditText(activity);
        amount.setSingleLine(true);
        amount.setContentDescription("预算金额，单位元");
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setHint("0.00");
        if (previous > 0) amount.setText(BigDecimal.valueOf(previous, 2).toPlainString());
        form.addView(amount);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        String title = total ? "本月总预算" : original == null ? "添加分类预算" : "调整分类预算";
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(title).setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("保存", null);
        if (previous > 0) builder.setNeutralButton("移除", null);
        AlertDialog dialog = builder.create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String category = name.getText().toString().trim();
            if (!total && category.isEmpty()) {
                name.setError("请输入分类名称");
                name.requestFocus();
                return;
            }
            String raw = amount.getText().toString().trim();
            long cents;
            try {
                if (!raw.matches("(?:[0-9]+(?:\\.[0-9]{0,2})?|\\.[0-9]{1,2})"))
                    throw new NumberFormatException();
                cents = new BigDecimal(raw).movePointRight(2).longValueExact();
                if (cents <= 0) throw new NumberFormatException();
            } catch (ArithmeticException | NumberFormatException e) {
                amount.setError("请输入大于零、最多两位小数的有效金额");
                return;
            }
            if (total) BudgetPlan.setTotal(store, month, cents);
            else if (!BudgetPlan.saveCategory(store, month, original, category, cents)) {
                name.setError("该分类已设置预算，请选择其他分类");
                return;
            }
            dialog.dismiss();
            refresh.run();
        });
        if (previous > 0) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                new AlertDialog.Builder(activity)
                        .setMessage(total ? "移除本月总预算？" : "移除本月“" + original + "”预算？")
                        .setNegativeButton("取消", null).setPositiveButton("移除", (confirm, which) -> {
                            BudgetPlan.remove(store, month, total ? "" : original);
                            dialog.dismiss();
                            refresh.run();
                        }).show());
    }

    private final class BudgetRing extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float percent;
        private final int color;

        BudgetRing(float percent, int color) {
            super(activity);
            this.percent = percent;
            this.color = color;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            float stroke = size * .085f;
            float center = size / 2f;
            float radius = center - stroke;
            paint.setStrokeWidth(stroke);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(LINE);
            canvas.drawCircle(center, center, radius, paint);
            paint.setColor(color);
            if (percent > 0) canvas.drawArc(center - radius, center - radius, center + radius,
                    center + radius, -90, 3.6f * percent, false, paint);
        }
    }
}
