package cn.suibi.ledger;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.database.DataSetObserver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static cn.suibi.ledger.LedgerViews.*;

public class MainActivity extends Activity {
    static final String[] CATEGORIES = {"餐饮", "购物", "交通", "居家", "娱乐", "其他"};
    static final String[] INCOME_CATEGORIES = {"工资", "奖金", "兼职", "其他收入"};
    private final DecimalFormat amountFormat = new DecimalFormat("#,##0.00",
            DecimalFormatSymbols.getInstance(Locale.CHINA));
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA);
    private final SimpleDateFormat dayFormat = new SimpleDateFormat("yyyy年M月d日", Locale.CHINA);
    private final DataSetObserver changes = new DataSetObserver() {
        @Override public void onChanged() {
            invalidateTabs();
        }
    };
    private final BroadcastReceiver dateChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { invalidateTabs(); }
    };

    private LedgerViews ui;
    private Store store;
    private FrameLayout root;
    private LinearLayout shell, ledgerPage, tabBar, editorPage;
    private FrameLayout content;
    private StatsPage statsPage;
    private Bundle savedStats;
    private boolean statistics, ledgerDirty = true, statsDirty = true;
    private int ledgerPosition, ledgerOffset;
    private ListView list;
    private boolean pendingOnly;
    private int year, month;
    private boolean editing;
    private boolean refund, income;
    private long quickNoteId;
    private long initialQuickNoteId;
    private String quickLabel = "";
    private long entryId, draftTime;
    private String source, category;
    private String initialAmount, initialNote, initialCategory;
    private long initialTime;
    private EditText amountInput, noteInput;
    private TextView categoryButton;
    private Object editorBackCallback;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new LedgerViews(this);
        store = new Store(this);
        PaymentListener.ensureChannel(this);
        root = ui.window(this);
        Calendar today = Calendar.getInstance();
        year = state == null ? today.get(Calendar.YEAR) : state.getInt("year");
        month = state == null ? today.get(Calendar.MONTH) + 1 : state.getInt("month");
        pendingOnly = state != null && state.getBoolean("pendingOnly");
        statistics = state != null && state.getBoolean("statistics");
        savedStats = state == null ? null : state.getBundle("stats");
        ledgerPosition = state == null ? 0 : state.getInt("ledgerPosition");
        ledgerOffset = state == null ? 0 : state.getInt("ledgerOffset");
        shell = fullPage();
        content = new FrameLayout(this);
        shell.addView(content, new LinearLayout.LayoutParams(MATCH, 0, 1));
        ledgerPage = ui.stack();
        ledgerPage.setFocusableInTouchMode(true);
        content.addView(ledgerPage);
        tabBar = ui.tabs(statistics, () -> selectTab(!statistics));
        shell.addView(tabBar);
        if (state != null && state.getBoolean("editing")) {
            entryId = state.getLong("id");
            refund = state.getBoolean("refund");
            income = state.getBoolean("income");
            quickNoteId = state.getLong("quickNoteId");
            initialQuickNoteId = state.getLong("initialQuickNoteId");
            quickLabel = state.getString("quickLabel", "");
            source = state.getString("source", "手动");
            category = state.getString("category", "");
            draftTime = state.getLong("draftTime");
            initialTime = state.getLong("initialTime");
            initialNote = state.getString("initialNote", "");
            initialAmount = state.getString("initialAmount", "");
            initialCategory = state.getString("initialCategory", "");
            buildEditor(state.getString("amount", ""), state.getString("note", ""));
        } else {
            selectTab(statistics);
            if (state == null) handleIntent(getIntent());
        }
    }

    @Override protected void onStart() {
        super.onStart();
        Store.changes.registerObserver(changes);
        IntentFilter dates = new IntentFilter(Intent.ACTION_DATE_CHANGED);
        dates.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        dates.addAction(Intent.ACTION_TIME_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dateChanges, dates, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(dateChanges, dates);
    }

    @Override protected void onStop() {
        unregisterReceiver(dateChanges);
        Store.changes.unregisterObserver(changes);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        CaptureStatus.reconnectIfNeeded(this);
        MonthlyReports.schedule(this);
        invalidateTabs();
    }

    @Override protected void onDestroy() {
        store.close();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        long id = intent.getLongExtra("entryId", -1);
        String receiptToken = intent.getStringExtra("receiptToken");
        int targetYear = intent.getIntExtra("reportYear", 0);
        int targetMonth = intent.getIntExtra("reportMonth", 0);
        intent.removeExtra("entryId");
        intent.removeExtra("receiptToken");
        intent.removeExtra("reportYear");
        intent.removeExtra("reportMonth");
        if (id > 0 && (!editing || id != entryId)) {
            confirmLeave(() -> openEntry(id, receiptToken));
        } else if (targetYear >= 1 && targetYear <= 9999 && targetMonth >= 1 && targetMonth <= 12) {
            confirmLeave(() -> {
                year = targetYear;
                month = targetMonth;
                pendingOnly = false;
                showHome(false);
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("year", year);
        state.putInt("month", month);
        state.putBoolean("pendingOnly", pendingOnly);
        rememberLedgerPosition();
        state.putInt("ledgerPosition", ledgerPosition);
        state.putInt("ledgerOffset", ledgerOffset);
        state.putBoolean("statistics", statistics);
        state.putBundle("stats", statsPage != null ? statsPage.saveState() : savedStats);
        state.putBoolean("editing", editing);
        if (!editing) return;
        state.putLong("id", entryId);
        state.putBoolean("refund", refund);
        state.putBoolean("income", income);
        state.putLong("quickNoteId", quickNoteId);
        state.putLong("initialQuickNoteId", initialQuickNoteId);
        state.putString("quickLabel", quickLabel);
        state.putLong("draftTime", draftTime);
        state.putLong("initialTime", initialTime);
        state.putString("category", category);
        state.putString("source", source);
        state.putString("amount", amountInput.getText().toString());
        state.putString("note", noteInput.getText().toString());
        state.putString("initialAmount", initialAmount);
        state.putString("initialNote", initialNote);
        state.putString("initialCategory", initialCategory);
    }

    private LinearLayout fullPage() {
        LinearLayout page = ui.stack();
        page.setFocusableInTouchMode(true);
        int widthDp = getResources().getConfiguration().screenWidthDp;
        root.addView(page, new FrameLayout.LayoutParams(widthDp > 640 ? ui.dp(640) : MATCH,
                MATCH, Gravity.CENTER_HORIZONTAL));
        return page;
    }

    private void rememberLedgerPosition() {
        if (!editing && ledgerPage.getVisibility() == View.VISIBLE && list != null && list.getChildCount() > 0) {
            ledgerPosition = list.getFirstVisiblePosition();
            ledgerOffset = list.getChildAt(0).getTop();
        }
    }

    private void invalidateTabs() {
        ledgerDirty = statsDirty = true;
        if (!editing) selectTab(statistics);
    }

    private void selectTab(boolean nextStatistics) {
        if (!statistics) rememberLedgerPosition();
        statistics = nextStatistics;
        ledgerPage.setVisibility(statistics ? View.GONE : View.VISIBLE);
        if (statistics && statsPage == null) {
            statsPage = new StatsPage(this, store, ui, savedStats);
            content.addView(statsPage.view);
            savedStats = null;
            statsDirty = false;
        }
        if (statsPage != null) statsPage.view.setVisibility(statistics ? View.VISIBLE : View.GONE);
        if (statistics && statsDirty) {
            statsPage.refresh();
            statsDirty = false;
        } else if (!statistics && ledgerDirty) {
            renderLedger();
            ledgerDirty = false;
        }
        ui.selectTab(tabBar, statistics);
        updateEditorBackGesture();
    }

    private void returnToTabs() {
        dismissKeyboard();
        if (editorPage != null) root.removeView(editorPage);
        editorPage = null;
        editing = false;
        shell.setVisibility(View.VISIBLE);
        selectTab(statistics);
    }

    private void showHome(boolean keepPosition) {
        if (!keepPosition) {
            list = null;
            ledgerPosition = ledgerOffset = 0;
        }
        statistics = false;
        ledgerDirty = true;
        returnToTabs();
    }

    private void renderLedger() {
        LinearLayout page = ledgerPage;
        page.removeAllViews();
        LinearLayout nav = ui.row();
        ui.pad(nav, 20, 8);
        nav.addView(ui.label("随笔账本", 20, INK, true), ui.weight());
        TextView settings = ui.button("记账设置", PAPER, FOREST, this::showSettings);
        nav.addView(settings);
        page.addView(nav);

        List<Store.Entry> entries = store.month(year, month);
        List<Store.Entry> visible = new ArrayList<>();
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        int pendingCount = 0;
        for (Store.Entry e : entries) {
            if (!e.refund && !e.income) {
                String group = categoryDisplay(e.category);
                BigDecimal value = BigDecimal.valueOf(e.cents, 2);
                totals.put(group, totals.getOrDefault(group, BigDecimal.ZERO).add(value));
                counts.put(group, counts.getOrDefault(group, 0) + 1);
            }
            if (e.note.trim().isEmpty()) pendingCount++;
            if (!pendingOnly || e.note.trim().isEmpty()) visible.add(e);
        }
        list = new ListView(this);
        list.setVerticalScrollBarEnabled(false);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(12));
        list.setSelector(android.R.color.transparent);
        LinearLayout header = ui.stack();
        addMonthCard(header, MonthTotals.of(entries), entries.size());
        if (!hasListener() || !canNotify()) addSetupBanner(header);
        if (!totals.isEmpty()) addBreakdown(header, totals, counts);
        ui.gap(header, 16);
        LinearLayout filters = ui.row();
        filters.addView(ui.label("账单明细", 19, INK, true), ui.weight());
        filters.addView(ui.button("全部", pendingOnly ? PAPER : PALE, FOREST, () -> filter(false)));
        ui.gap(filters, 4);
        filters.addView(ui.button("待备注 " + pendingCount, pendingOnly ? PALE : PAPER, FOREST,
                () -> filter(true)));
        header.addView(filters);
        ui.gap(header, 6);
        if (visible.isEmpty()) {
            LinearLayout empty = ui.card(CARD);
            empty.addView(ui.label(pendingOnly ? "没有待补的备注" : "这个月还没有记录", 17, INK, true));
            ui.gap(empty, 6);
            empty.addView(ui.label(pendingOnly ? "新收到的付款和退款记录会出现在这里。" : "点下方“记一笔”添加支出、收入或退款。",
                    14, MUTED, false));
            if (!pendingOnly && hasListener()) {
                ui.gap(empty, 8);
                empty.addView(ui.button("付款或退款后没有记录？查看诊断", PALE, FOREST,
                        () -> startActivity(new Intent(this, DiagnosticsActivity.class))));
            }
            header.addView(empty);
        }
        list.addHeaderView(header, null, false);
        list.setAdapter(new EntryAdapter(visible));
        list.setOnItemClickListener((parent, row, index, id) -> {
            Object item = parent.getItemAtPosition(index);
            if (item instanceof Store.Entry) openEntry(((Store.Entry) item).id);
        });
        page.addView(list, new LinearLayout.LayoutParams(MATCH, 0, 1));
        list.setSelectionFromTop(Math.min(ledgerPosition, list.getCount() - 1), ledgerOffset);
        LinearLayout footer = ui.stack();
        ui.pad(footer, 16, 8);
        footer.addView(ui.button("＋  记一笔", FOREST, CARD, this::startManual));
        page.addView(footer);
    }

    private void filter(boolean next) {
        if (pendingOnly == next) return;
        pendingOnly = next;
        showHome(true);
    }

    private static String categoryDisplay(String category) {
        return category == null || category.trim().isEmpty() ? "未分类" : category;
    }

    private void addMonthCard(LinearLayout header, MonthTotals totals, int count) {
        LinearLayout hero = ui.card(FOREST);
        LinearLayout monthRow = ui.row();
        monthRow.addView(ui.label(year + "年" + month + "月", 20, CARD, true), ui.weight());
        TextView back = ui.button("‹", FOREST, CARD, () -> changeMonth(-1));
        back.setTextSize(26);
        back.setContentDescription("上个月");
        monthRow.addView(back, ui.dp(48), WRAP);
        TextView forward = ui.button("›", FOREST, CARD, () -> changeMonth(1));
        forward.setTextSize(26);
        forward.setContentDescription("下个月");
        monthRow.addView(forward, ui.dp(48), WRAP);
        hero.addView(monthRow);
        ui.gap(hero, 12);
        TextView amountTitle = ui.label("本月净支出", 15, 0xffc6e1cc, false);
        String net = (totals.net.signum() < 0 ? "-¥ " : "¥ ") + amountFormat.format(totals.net.abs());
        TextView sum = ui.label(net, 34, CARD, true);
        sum.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hero.addView(amountTitle);
        hero.addView(sum);
        ui.gap(hero, 12);
        addMonthPair(hero, "本月支出", totals.spent, "本月到账退款", totals.refunded);
        if (totals.income.signum() > 0) {
            ui.gap(hero, 8);
            addMonthPair(hero, "本月收入", totals.income, "本月结余", totals.balance);
        }
        ui.gap(hero, 10);
        hero.addView(ui.label("共 " + count + " 笔", 13, 0xffc6e1cc, false));
        header.addView(hero);
    }

    private void addMonthPair(LinearLayout hero, String firstLabel, BigDecimal first,
                              String secondLabel, BigDecimal second) {
        String[] labels = {firstLabel, secondLabel};
        String[] values = {"¥ " + amountFormat.format(first), "¥ " + amountFormat.format(second)};
        LinearLayout pair = ui.row();
        for (int i = 0; i < labels.length; i++) {
            LinearLayout column = ui.stack();
            column.addView(ui.label(labels[i], 14, 0xffc6e1cc, false));
            column.addView(ui.label(values[i], 19, CARD, true));
            pair.addView(column, ui.weight());
        }
        hero.addView(pair);
    }

    private void changeMonth(int delta) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(year, month - 1, 1);
        calendar.add(Calendar.MONTH, delta);
        year = calendar.get(Calendar.YEAR);
        month = calendar.get(Calendar.MONTH) + 1;
        showHome(false);
    }

    private void addBreakdown(LinearLayout header, Map<String, BigDecimal> totals,
                              Map<String, Integer> counts) {
        ui.gap(header, 12);
        LinearLayout breakdown = ui.card(CARD);
        breakdown.addView(ui.label("支出按用途汇总", 18, INK, true));
        List<String> sorted = new ArrayList<>(totals.keySet());
        Collections.sort(sorted, (a, b) -> totals.get(b).compareTo(totals.get(a)));
        for (String name : sorted) {
            ui.gap(breakdown, 8);
            LinearLayout row = ui.row();
            row.addView(ui.label(name, 15, MUTED, false), ui.weight());
            row.addView(ui.label(counts.get(name) + " 笔", 13, MUTED, false));
            ui.gap(row, 14);
            row.addView(ui.label("¥ " + amountFormat.format(totals.get(name)), 16, INK, true));
            breakdown.addView(row);
        }
        header.addView(breakdown);
    }

    private final class EntryAdapter extends BaseAdapter {
        private final List<Store.Entry> entries;
        EntryAdapter(List<Store.Entry> entries) { this.entries = entries; }
        @Override public int getCount() { return entries.size(); }
        @Override public Store.Entry getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            EntryRow row = convertView instanceof EntryRow ? (EntryRow) convertView : new EntryRow();
            row.bind(getItem(position));
            return row;
        }
    }

    private final class EntryRow extends LinearLayout {
        private final TextView title, details, value;
        EntryRow() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, ui.dp(6));
            LinearLayout body = ui.row();
            ui.pad(body, 16, 12);
            body.setBackground(ui.shape(CARD, 12, true));
            LinearLayout left = ui.stack();
            title = ui.label("", 16, INK, true);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            details = ui.label("", 13, MUTED, false);
            left.addView(title);
            ui.gap(left, 3);
            left.addView(details);
            body.addView(left, ui.weight());
            ui.gap(body, 10);
            value = ui.label("", 18, INK, true);
            body.addView(value);
            addView(body);
        }
        void bind(Store.Entry entry) {
            boolean pending = entry.note.trim().isEmpty();
            title.setText(pending ? (entry.refund ? "补充退款备注" : entry.income ? "补充收入备注" : "补充用途备注") : entry.note);
            title.setTextColor(pending ? WARM : INK);
            details.setText((entry.refund ? "退款 · " : entry.income ? "收入 · " : "") + dateFormat.format(entry.timestamp) + " · " + entry.source
                    + " · " + categoryDisplay(entry.category));
            value.setText((entry.refund || entry.income ? "+¥ " : "¥ ") + amountFormat.format(BigDecimal.valueOf(entry.cents, 2)));
            value.setTextColor(entry.refund || entry.income ? FOREST : INK);
        }
    }

    private boolean hasListener() {
        return CaptureStatus.hasAccess(this);
    }

    private boolean canNotify() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        android.app.NotificationChannel channel = manager.getNotificationChannel("payment_notes");
        return manager.areNotificationsEnabled()
                && channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE
                && (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED);
    }

    private void addSetupBanner(LinearLayout header) {
        ui.gap(header, 12);
        TextView banner = ui.button(!hasListener() ? "开启付款和退款通知识别" : "开启记账提醒", PALE,
                FOREST, this::showSettings);
        header.addView(banner);
    }

    private void showSettings() {
        LinearLayout settings = ui.stack();
        ScrollView options = new ScrollView(this);
        options.addView(settings);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("记账设置").setView(options)
                .setPositiveButton("完成", null).create();
        ui.pad(settings, 22, 12);
        settings.addView(ui.button("备份与恢复", CARD, FOREST, () -> {
            dialog.dismiss();
            startActivity(new Intent(this, BackupActivity.class));
        }));
        ui.gap(settings, 10);
        settings.addView(ui.button("付款识别诊断", PALE, FOREST, () -> {
            dialog.dismiss();
            startActivity(new Intent(this, DiagnosticsActivity.class));
        }));
        ui.gap(settings, 12);
        settings.addView(ui.label("在本机识别微信、支付宝的付款和退款到账通知。通知中需要包含金额。",
                15, INK, false));
        ui.gap(settings, 14);
        settings.addView(ui.button(hasListener() ? "通知使用权 · 已开启" : "授予通知使用权",
                PALE, FOREST, () -> {
                    dialog.dismiss();
                    openSettings(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                }));
        ui.gap(settings, 10);
        settings.addView(ui.label("展开付款提醒可直接点常用备注，点「更多」可编辑。横幅和月度汇总可在系统通知设置中调整。",
                14, MUTED, false));
        ui.gap(settings, 8);
        settings.addView(ui.button(canNotify() ? "管理记账提醒" : "允许记账提醒", CARD, FOREST, () -> {
            dialog.dismiss();
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED && (!getPreferences(MODE_PRIVATE).getBoolean("asked", false)
                    || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5);
            } else {
                openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
        }));
        dialog.show();
    }

    private void openSettings(Intent action) {
        try {
            startActivity(action);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "请在系统设置中查找“通知使用权”或“应用通知”。", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 5) invalidateTabs();
    }

    private void startManual() {
        Calendar date = Calendar.getInstance();
        if (year != date.get(Calendar.YEAR) || month != date.get(Calendar.MONTH) + 1) {
            date.set(year, month - 1, 1);
        }
        entryId = 0;
        refund = false;
        income = false;
        quickNoteId = 0;
        quickLabel = "";
        source = "手动";
        initDraft("", "", "", date.getTimeInMillis());
    }

    private void openEntry(long id) {
        openEntry(id, null);
    }

    private void openEntry(long id, String receiptToken) {
        Store.Entry entry = receiptToken == null ? store.get(id) : store.getFromReminder(id, receiptToken);
        if (entry == null) {
            Toast.makeText(this, receiptToken == null ? "这笔记录已删除" : "提醒已失效，可在账本中查看记录",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        entryId = id;
        refund = entry.refund;
        income = entry.income;
        quickNoteId = entry.quickNoteId;
        quickLabel = quickNoteId > 0 ? QuickNotes.label(store, quickNoteId) : "";
        source = entry.source;
        initDraft(BigDecimal.valueOf(entry.cents, 2).toPlainString(), entry.note, entry.category, entry.timestamp);
    }

    private void initDraft(String amount, String note, String group, long timestamp) {
        initialQuickNoteId = quickNoteId;
        initialAmount = amount;
        initialNote = note;
        initialCategory = category = group;
        initialTime = draftTime = timestamp;
        buildEditor(amount, note);
    }

    private void buildEditor(String amount, String note) {
        if (!editing) rememberLedgerPosition();
        editing = true;
        updateEditorBackGesture();
        shell.setVisibility(View.GONE);
        if (editorPage != null) root.removeView(editorPage);
        LinearLayout page = editorPage = fullPage();
        LinearLayout nav = ui.row();
        ui.pad(nav, 8, 6);
        nav.addView(ui.button("‹  返回", PAPER, FOREST, this::onBackPressed));
        page.addView(nav);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout form = ui.stack();
        ui.pad(form, 18, 8);
        String kind = kind();
        form.addView(ui.label((entryId == 0 ? "记一笔" : "编辑这笔") + kind, 26, INK, true));
        ui.gap(form, 4);
        TextView date = ui.label(editorDate(), 14, MUTED, false);
        form.addView(date);
        if (entryId == 0) {
            date.setMinHeight(ui.dp(44));
            date.setGravity(Gravity.CENTER_VERTICAL);
            date.setTextColor(FOREST);
            date.setFocusable(true);
            date.setOnClickListener(v -> pickDay(date));
        }
        ui.gap(form, 16);
        LinearLayout fields = ui.card(CARD);
        if (entryId == 0) {
            LinearLayout types = ui.row();
            types.addView(typeButton("支出"), ui.weight());
            ui.gap(types, 8);
            types.addView(typeButton("收入"), ui.weight());
            ui.gap(types, 8);
            types.addView(typeButton("退款"), ui.weight());
            fields.addView(types);
            ui.gap(fields, 12);
        }
        fields.addView(ui.label(kind + "金额（元）", 15, MUTED, true));
        amountInput = input(amount, "0.00", true);
        fields.addView(amountInput);
        ui.gap(fields, 20);
        fields.addView(ui.label(noteTitle(), 16, INK, true));
        noteInput = input(note, refund ? "退款对应哪笔消费？" : income ? "这笔收入从哪儿来？" : "这笔钱用在哪儿了？", false);
        fields.addView(noteInput);
        ui.gap(fields, 10);
        LinearLayout chips = ui.stack();
        fields.addView(chips);
        renderQuickNotes(chips);
        ui.gap(fields, 8);
        LinearLayout cat = ui.row();
        cat.addView(ui.label(categoryTitle(), 15, INK, true), ui.weight());
        categoryButton = ui.button("", CARD, FOREST, this::chooseCategory);
        setCategory(category);
        cat.addView(categoryButton);
        fields.addView(cat);
        form.addView(fields);
        if (entryId > 0) {
            ui.gap(form, 10);
            form.addView(ui.button("删除这笔记录", PAPER, 0xff8e392d, this::confirmDelete));
        }
        ui.gap(form, 12);
        scroll.addView(form);
        page.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        LinearLayout actions = ui.stack();
        ui.pad(actions, 16, 8);
        actions.addView(ui.button("保存记录", FOREST, CARD, this::saveDraft));
        page.addView(actions);
    }

    private void renderQuickNotes(LinearLayout chips) {
        QuickNotes.render(this, chips, store, refund, income, (id, label, group) -> {
            quickNoteId = id;
            quickLabel = label;
            noteInput.setText(label);
            noteInput.setSelection(noteInput.length());
            if (!group.isEmpty()) setCategory(group);
        }, () -> renderQuickNotes(chips));
    }

    private String kind() { return refund ? "退款" : income ? "收入" : "支出"; }
    private String noteTitle() { return refund ? "退款备注" : income ? "收入备注" : "用途备注"; }
    private String categoryTitle() { return refund ? "原消费分类" : income ? "收入分类" : "用途分类"; }

    private TextView typeButton(String kind) {
        boolean selected = kind.equals(kind());
        TextView button = ui.button(kind, selected ? PALE : CARD, FOREST, () -> {
            if (selected) return;
            boolean wasIncome = income;
            refund = "退款".equals(kind);
            income = "收入".equals(kind);
            quickNoteId = 0;
            quickLabel = "";
            if (income != wasIncome) category = "";
            buildEditor(amountInput.getText().toString(), noteInput.getText().toString());
        });
        button.setSelected(selected);
        return button;
    }

    private String editorDate() {
        return source + "  ·  " + (refund ? "到账日 " : "") + dayFormat.format(draftTime)
                + (entryId == 0 ? "  ▾" : "");
    }

    private EditText input(String value, String hint, boolean money) {
        EditText field = new EditText(this);
        field.setTextColor(INK);
        field.setHintTextColor(0xff6c7972);
        field.setTextSize(money ? 30 : 17);
        field.setMinHeight(ui.dp(50));
        field.setBackgroundTintList(ColorStateList.valueOf(FOREST));
        field.setSingleLine(money);
        field.setInputType(money ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(money ? 20 : 300)});
        field.setHint(hint);
        field.setContentDescription(money ? kind() + "金额，单位元" : noteTitle());
        field.setText(value);
        return field;
    }

    private void pickDay(TextView date) {
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(draftTime);
        new DatePickerDialog(this, (picker, y, m, d) -> {
            value.set(y, m, d);
            draftTime = value.getTimeInMillis();
            date.setText(editorDate());
        }, value.get(Calendar.YEAR), value.get(Calendar.MONTH), value.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void chooseCategory() {
        LinkedHashSet<String> groups = new LinkedHashSet<>(Arrays.asList(income ? INCOME_CATEGORIES : CATEGORIES));
        if (!income) groups.addAll(BudgetPlan.categories(store));
        if (!category.isEmpty()) groups.add(category);
        groups.add("未分类");
        String[] choices = groups.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("选择" + categoryTitle()).setItems(choices, (dialog, index) ->
                setCategory("未分类".equals(choices[index]) ? "" : choices[index])).show();
    }

    private void setCategory(String next) {
        category = next;
        categoryButton.setText(categoryDisplay(category) + "  ▾");
    }

    private void saveDraft() {
        long cents;
        try {
            BigDecimal value = new BigDecimal(amountInput.getText().toString().trim());
            cents = value.movePointRight(2).longValueExact();
            if (cents <= 0) throw new ArithmeticException();
        } catch (NumberFormatException | ArithmeticException e) {
            amountInput.setError("请输入大于 0 的金额，最多两位小数");
            amountInput.requestFocus();
            return;
        }
        String note = noteInput.getText().toString().trim();
        // Appending detail to a picked option counts once. Replacing its text counts the new note.
        boolean keptSelection = quickNoteId == initialQuickNoteId && note.equals(initialNote);
        boolean keptLabel = !quickLabel.isEmpty() && note.contains(quickLabel);
        long picked = !note.isEmpty() && (keptSelection || keptLabel)
                && !QuickNotes.label(store, quickNoteId).isEmpty() ? quickNoteId : 0;
        boolean saved;
        try {
            saved = entryId == 0 ? store.addManual(cents, category, note, draftTime, refund, income, picked) > 0
                    : store.save(entryId, cents, category, note, picked);
        } catch (android.database.sqlite.SQLiteException error) {
            Toast.makeText(this, "无法写入账本，请检查可用存储空间后重试", Toast.LENGTH_LONG).show();
            return;
        }
        if (!saved) {
            Toast.makeText(this, "保存失败，请检查记录后重试", Toast.LENGTH_LONG).show();
            return;
        }
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(draftTime);
        if (!statistics && (year != date.get(Calendar.YEAR) || month != date.get(Calendar.MONTH) + 1)) {
            year = date.get(Calendar.YEAR);
            month = date.get(Calendar.MONTH) + 1;
            list = null;
            ledgerPosition = ledgerOffset = 0;
        }
        if (entryId > 0) clearEntryReminder();
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
        ledgerDirty = statsDirty = true;
        returnToTabs();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this).setTitle("删除这笔" + kind() + "？")
                .setMessage("该笔金额会从当月汇总中移除。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    store.delete(entryId);
                    clearEntryReminder();
                    ledgerDirty = statsDirty = true;
                    returnToTabs();
                }).show();
    }

    private void clearEntryReminder() {
        getSystemService(NotificationManager.class).cancel("entry:" + entryId, 0);
    }

    private void confirmLeave(Runnable proceed) {
        if (editing && (!amountInput.getText().toString().equals(initialAmount)
                || !noteInput.getText().toString().equals(initialNote)
                || !category.equals(initialCategory) || draftTime != initialTime || (entryId == 0 && (refund || income)))) {
            new AlertDialog.Builder(this).setTitle("放弃未保存的修改？")
                    .setNegativeButton("继续编辑", null)
                    .setPositiveButton("放弃修改", (dialog, which) -> proceed.run()).show();
        } else {
            proceed.run();
        }
    }

    private void dismissKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private void updateEditorBackGesture() {
        if (Build.VERSION.SDK_INT < 33) return;
        if ((editing || statistics) && editorBackCallback == null) {
            android.window.OnBackInvokedCallback callback = this::onBackPressed;
            editorBackCallback = callback;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
        } else if (!editing && !statistics && editorBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) editorBackCallback);
            editorBackCallback = null;
        }
    }

    @Override public void onBackPressed() {
        if (editing) confirmLeave(this::returnToTabs);
        else if (statistics) selectTab(false);
        else super.onBackPressed();
    }
}
