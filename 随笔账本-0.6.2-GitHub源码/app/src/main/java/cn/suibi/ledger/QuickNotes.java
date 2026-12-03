package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

import static cn.suibi.ledger.LedgerViews.*;

final class QuickNotes {
    static final int EXPENSE = 0, REFUND = 1, INCOME = 2;
    private static final String TABLE = "quick_notes";
    private static final String[][] EXPENSE_DEFAULTS = {
            {"早餐", "餐饮"}, {"午饭", "餐饮"}, {"晚饭", "餐饮"},
            {"买菜", "居家"}, {"交通", "交通"}, {"日用品", "购物"}
    };

    interface Pick {
        void select(long id, String label, String category);
    }

    static final class Item {
        final long id;
        final String label, category;
        Item(Cursor row) {
            id = row.getLong(0);
            label = row.getString(1);
            category = row.getString(2);
        }
    }

    static void createTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE quick_notes (id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "kind INTEGER NOT NULL CHECK(kind IN (0,1,2)), label TEXT NOT NULL, "
                + "category TEXT NOT NULL, UNIQUE(kind, label))");
        for (String[] pair : EXPENSE_DEFAULTS) save(db, EXPENSE, 0, pair[0], pair[1]);
        for (String text : new String[]{"退货退款", "取消订单", "退还差价"}) save(db, REFUND, 0, text, "");
        for (String text : MainActivity.INCOME_CATEGORIES) save(db, INCOME, 0, text, text);
    }

    static long save(SQLiteDatabase db, int kind, long id, String label, String category) {
        String cleaned = strip(label);
        if (cleaned.isEmpty()) throw new IllegalArgumentException("请输入快捷备注");
        ContentValues values = new ContentValues();
        values.put("label", cleaned);
        values.put("category", strip(category));
        try {
            if (id == 0) {
                values.put("kind", kind);
                return db.insertOrThrow(TABLE, null, values);
            }
            if (db.update(TABLE, values, "id = ? AND kind = ?", new String[]{"" + id, "" + kind}) == 0) {
                throw new IllegalArgumentException("这项备注已删除");
            }
            return id;
        } catch (SQLiteConstraintException duplicate) {
            throw new IllegalArgumentException("这个类型中已有相同的备注");
        }
    }

    private static String strip(String value) {
        return value == null ? "" : value.replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$", "");
    }

    static void delete(SQLiteDatabase db, long id) {
        String[] args = {Long.toString(id)};
        db.beginTransaction();
        try {
            db.execSQL("UPDATE entries SET quick_note_id = NULL WHERE quick_note_id = ?", args);
            db.delete(TABLE, "id = ?", args);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static String label(Store store, long id) {
        if (id <= 0) return "";
        try (Cursor row = store.getReadableDatabase().query(TABLE, new String[]{"label"}, "id = ?",
                new String[]{Long.toString(id)}, null, null, null)) {
            return row.moveToFirst() ? row.getString(0) : "";
        }
    }

    static List<Item> ranked(SQLiteDatabase db, int kind, LocalDate today, ZoneId zone) {
        long start = today.minusDays(9).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        // A selected label keeps its identity through renames and appended detail. Old and typed
        // entries without a link count only when their entire note equals a label of this kind.
        String sql = "WITH usage AS (SELECT COALESCE(e.quick_note_id, typed.id) AS preset, COUNT(*) AS n "
                + "FROM entries e LEFT JOIN quick_notes typed ON e.quick_note_id IS NULL "
                + "AND typed.kind = ? AND typed.label = e.note "
                + "WHERE e.occurred_at >= ? AND e.occurred_at < ? AND e.is_refund = ? AND e.is_income = ? "
                + "GROUP BY COALESCE(e.quick_note_id, typed.id)) "
                + "SELECT q.id, q.label, q.category FROM quick_notes q LEFT JOIN usage ON usage.preset = q.id "
                + "WHERE q.kind = ? ORDER BY COALESCE(usage.n,0) DESC, q.id LIMIT 12";
        String[] args = {"" + kind, "" + start, "" + end, kind == REFUND ? "1" : "0",
                kind == INCOME ? "1" : "0", "" + kind};
        try (Cursor rows = db.rawQuery(sql, args)) {
            return items(rows);
        }
    }

    private static List<Item> items(Cursor rows) {
        List<Item> list = new ArrayList<>();
        while (rows.moveToNext()) list.add(new Item(rows));
        return list;
    }

    static void render(Activity activity, LinearLayout parent, Store store, boolean refund, boolean income,
                       Pick pick, Runnable onChanged) {
        parent.removeAllViews();
        int kind = income ? INCOME : refund ? REFUND : EXPENSE;
        LedgerViews ui = new LedgerViews(activity);
        ZoneId zone = ZoneId.systemDefault();
        List<Item> shown = ranked(store.getReadableDatabase(), kind, LocalDate.now(zone), zone);
        int columns = activity.getResources().getConfiguration().fontScale >= 1.4f ? 2 : 3;
        for (int start = 0; start < shown.size(); start += columns) {
            LinearLayout row = ui.row();
            for (int col = 0; col < columns; col++) {
                if (col > 0) ui.gap(row, 6);
                if (start + col >= shown.size()) {
                    row.addView(new View(activity), ui.weight());
                    continue;
                }
                Item item = shown.get(start + col);
                TextView chip = ui.button(item.label, PALE, FOREST,
                        () -> pick.select(item.id, item.label, item.category));
                chip.setMaxLines(2);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(chip, ui.weight());
            }
            parent.addView(row);
            ui.gap(parent, 6);
        }
        parent.addView(ui.button("管理快捷备注", CARD, FOREST,
                () -> manage(activity, store, kind, pick, onChanged)));
    }

    private static void manage(Activity activity, Store store, int kind, Pick pick, Runnable onChanged) {
        List<Item> options;
        try (Cursor rows = store.getReadableDatabase().query(TABLE, new String[]{"id", "label", "category"},
                "kind = ?", new String[]{"" + kind}, null, null, "id")) {
            options = items(rows);
        }
        String[] titles = new String[options.size()];
        for (int i = 0; i < titles.length; i++) {
            Item option = options.get(i);
            titles[i] = option.category.isEmpty() ? option.label : option.label + "  ·  " + option.category;
        }
        AlertDialog.Builder menu = new AlertDialog.Builder(activity).setTitle("管理快捷备注")
                .setPositiveButton("新增备注", (d, w) -> edit(activity, store, kind, null, pick, onChanged))
                .setNegativeButton("完成", null);
        if (options.isEmpty()) menu.setMessage("还没有快捷备注");
        else menu.setItems(titles, (d, which) -> {
            Item item = options.get(which);
            new AlertDialog.Builder(activity).setTitle(item.label)
                    .setItems(new String[]{"填入此项", "编辑备注"}, (dialog, action) -> {
                        if (action == 0) pick.select(item.id, item.label, item.category);
                        else edit(activity, store, kind, item, pick, onChanged);
                    }).setNegativeButton("取消", null).show();
        });
        menu.show();
    }

    private static void edit(Activity activity, Store store, int kind, Item original, Pick pick, Runnable onChanged) {
        LedgerViews ui = new LedgerViews(activity);
        LinearLayout form = ui.stack();
        ui.pad(form, 20, 8);
        form.addView(ui.label("备注文字", 15, MUTED, true));
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
        name.setHint("填写备注");
        name.setText(original == null ? "" : original.label);
        form.addView(name);
        ui.gap(form, 12);
        form.addView(ui.label("关联分类", 15, MUTED, true));
        AutoCompleteTextView category = new AutoCompleteTextView(activity);
        category.setSingleLine(true);
        category.setInputType(InputType.TYPE_CLASS_TEXT);
        category.setHint("选择或输入分类，留空沿用当前分类");
        LinkedHashSet<String> categories = new LinkedHashSet<>(Arrays.asList(
                kind == INCOME ? MainActivity.INCOME_CATEGORIES : MainActivity.CATEGORIES));
        if (kind != INCOME) categories.addAll(BudgetPlan.categories(store));
        if (original != null && !original.category.isEmpty()) categories.add(original.category);
        category.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_dropdown_item_1line,
                new ArrayList<>(categories)));
        category.setThreshold(1);
        category.setText(original == null ? "" : original.category, false);
        category.setOnClickListener(v -> category.showDropDown());
        form.addView(category);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(original == null ? "新增快捷备注" : "编辑快捷备注").setView(form)
                .setPositiveButton("保存", null).setNegativeButton("取消", null);
        if (original != null) builder.setNeutralButton("删除", (d, w) -> {
            delete(store.getWritableDatabase(), original.id);
            onChanged.run();
            manage(activity, store, kind, pick, onChanged);
        });
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                save(store.getWritableDatabase(), kind, original == null ? 0 : original.id,
                        name.getText().toString(), category.getText().toString());
            } catch (IllegalArgumentException invalid) {
                name.setError(invalid.getMessage());
                return;
            }
            dialog.dismiss();
            onChanged.run();
            manage(activity, store, kind, pick, onChanged);
        });
    }
}
