package cn.suibi.ledger;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A calendar month's limits and actuals, in cents. The empty budget name denotes the total. */
final class BudgetPlan {
    private static final String TABLE = "monthly_budgets";
    private static final String KEY = "month = ? AND category = ?";
    final Map<String, Long> limits = new LinkedHashMap<>();
    final Map<String, BigDecimal> usedByCategory = new LinkedHashMap<>();
    long totalLimit;
    BigDecimal used = BigDecimal.ZERO;
    BigDecimal allocated = BigDecimal.ZERO;
    BigDecimal usedWithoutLimit = BigDecimal.ZERO;

    BigDecimal remainingCents() {
        return BigDecimal.valueOf(totalLimit).subtract(used);
    }

    static int daysLeftInMonth(LocalDate today) {
        return today.lengthOfMonth() - today.getDayOfMonth() + 1;
    }

    BigDecimal dailyAvailableCents(LocalDate today) {
        return remainingCents().max(BigDecimal.ZERO)
                .divide(BigDecimal.valueOf(daysLeftInMonth(today)), 0, RoundingMode.DOWN);
    }

    static void createTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " (month TEXT NOT NULL, category TEXT NOT NULL, "
                + "cents INTEGER NOT NULL CHECK(cents > 0), PRIMARY KEY(month, category))");
    }

    static BudgetPlan load(Store store, YearMonth month) {
        BudgetPlan plan = new BudgetPlan();
        try (Cursor rows = store.getReadableDatabase().query(TABLE, new String[]{"category", "cents"},
                "month = ?", new String[]{month.toString()}, null, null, "category")) {
            while (rows.moveToNext()) {
                String category = rows.getString(0);
                long amount = rows.getLong(1);
                if (category.isEmpty()) {
                    plan.totalLimit = amount;
                } else {
                    plan.limits.put(category, amount);
                    plan.allocated = plan.allocated.add(BigDecimal.valueOf(amount));
                }
            }
        }
        for (Store.Entry entry : store.month(month.getYear(), month.getMonthValue())) {
            if (entry.income) continue;
            BigDecimal amount = BigDecimal.valueOf(entry.cents);
            if (entry.refund) amount = amount.negate();
            plan.used = plan.used.add(amount);
            String category = entry.category.isEmpty() ? "未分类" : entry.category;
            plan.usedByCategory.merge(category, amount, BigDecimal::add);
            if (!plan.limits.containsKey(category)) plan.usedWithoutLimit = plan.usedWithoutLimit.add(amount);
        }
        return plan;
    }

    static List<String> categories(Store store) {
        List<String> names = new ArrayList<>();
        try (Cursor rows = store.getReadableDatabase().query(true, TABLE, new String[]{"category"},
                "category <> ''", null, null, null, "category", null)) {
            while (rows.moveToNext()) names.add(rows.getString(0));
        }
        return names;
    }

    static void setTotal(Store store, YearMonth month, long cents) {
        store.getWritableDatabase().replaceOrThrow(TABLE, null, values(month, "", cents));
    }

    /** Changing the category selects a different group of entries for this budget line. */
    static boolean saveCategory(Store store, YearMonth month, String original, String category, long cents) {
        String name = category.trim();
        if (name.isEmpty() || (original != null && original.isEmpty())) {
            throw new IllegalArgumentException("A category name is required");
        }
        ContentValues values = values(month, name, cents);
        SQLiteDatabase db = store.getWritableDatabase();
        if (original == null) {
            return db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1;
        }
        return db.updateWithOnConflict(TABLE, values, KEY, new String[]{month.toString(), original},
                SQLiteDatabase.CONFLICT_IGNORE) == 1;
    }

    static void remove(Store store, YearMonth month, String category) {
        store.getWritableDatabase().delete(TABLE, KEY, new String[]{month.toString(), category});
    }

    private static ContentValues values(YearMonth month, String name, long cents) {
        if (cents <= 0) throw new IllegalArgumentException("Budget must be positive");
        ContentValues values = new ContentValues(3);
        values.put("month", month.toString());
        values.put("category", name);
        values.put("cents", cents);
        return values;
    }
}
