package cn.suibi.ledger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DataSetObservable;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

public final class Store extends SQLiteOpenHelper {
    private static final String REFUND_COLUMN = "is_refund INTEGER NOT NULL DEFAULT 0 CHECK(is_refund IN (0,1))";
    private static final String INCOME_COLUMN = "is_income INTEGER NOT NULL DEFAULT 0 "
            + "CHECK(is_income IN (0,1) AND (is_income=0 OR is_refund=0))";
    private static final String CREATE_CAPTURED_EVENTS = "CREATE TABLE captured_events ("
            + "source TEXT NOT NULL, event_key TEXT NOT NULL, " + REFUND_COLUMN + ", "
            + "PRIMARY KEY(source, event_key, is_refund))";
    static final DataSetObservable changes = new DataSetObservable();
    private static final String[] ENTRY_COLUMNS = {
            "id", "source", "cents", "occurred_at", "category", "note", "is_refund", "is_income", "quick_note_id"
    };

    public static final class Entry {
        public final long id;
        public final String source;
        public final long cents;
        public final long timestamp;
        public final String category;
        public final String note;
        public final boolean refund;
        public final boolean income;
        public final long quickNoteId;

        public Entry(long id, String source, long cents, long timestamp, String category, String note) {
            this(id, source, cents, timestamp, category, note, false);
        }

        public Entry(long id, String source, long cents, long timestamp, String category, String note,
                     boolean refund) {
            this(id, source, cents, timestamp, category, note, refund, false, 0);
        }

        Entry(long id, String source, long cents, long timestamp, String category, String note,
              boolean refund, boolean income, long quickNoteId) {
            this.id = id;
            this.source = source;
            this.cents = cents;
            this.timestamp = timestamp;
            this.category = category;
            this.note = note;
            this.refund = refund;
            this.income = income;
            this.quickNoteId = quickNoteId;
        }
    }

    public Store(Context context) {
        super(context.getApplicationContext(), "ledger.db", null, 4);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // A notification can still refer to a deleted row. Never recycle its ID.
        db.execSQL("CREATE TABLE entries ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "source TEXT NOT NULL, "
                + "cents INTEGER NOT NULL CHECK(cents > 0), "
                + "occurred_at INTEGER NOT NULL, "
                + "category TEXT NOT NULL, "
                + "note TEXT NOT NULL, " + REFUND_COLUMN + ", " + INCOME_COLUMN + ", quick_note_id INTEGER)");
        db.execSQL("CREATE INDEX entries_by_time ON entries(occurred_at, id)");
        // Keep the opaque event key after a user removes an incorrect expense.
        db.execSQL(CREATE_CAPTURED_EVENTS);
        BudgetPlan.createTables(db);
        QuickNotes.createTables(db);
        NotificationNotes.createTables(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 1 || newVersion != 4) {
            throw new IllegalStateException("No ledger migration from " + oldVersion + " to " + newVersion);
        }
        // SQLiteOpenHelper runs all migration statements and the version change in one transaction.
        if (oldVersion == 1) {
            db.execSQL("ALTER TABLE entries ADD COLUMN " + REFUND_COLUMN);
            db.execSQL("ALTER TABLE captured_events RENAME TO captured_events_v1");
            db.execSQL(CREATE_CAPTURED_EVENTS);
            db.execSQL("INSERT INTO captured_events(source, event_key, is_refund) "
                    + "SELECT source, event_key, 0 FROM captured_events_v1");
            db.execSQL("DROP TABLE captured_events_v1");
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE entries ADD COLUMN " + INCOME_COLUMN);
            db.execSQL("ALTER TABLE entries ADD COLUMN quick_note_id INTEGER");
            BudgetPlan.createTables(db);
            QuickNotes.createTables(db);
        }
        NotificationNotes.createTables(db);
    }

    public long capture(String source, String eventKey, long cents, long timestamp) {
        return capture(source, eventKey, cents, timestamp, false);
    }

    public long capture(String source, String eventKey, long cents, long timestamp, boolean refund) {
        return capture(source, eventKey, cents, timestamp, refund, null);
    }

    long capture(String source, String eventKey, long cents, long timestamp, boolean refund, String receiptToken) {
        return capture(source, eventKey, cents, timestamp, refund, receiptToken, null);
    }

    long capture(String source, String eventKey, long cents, long timestamp, boolean refund, String receiptToken,
                 AlipayGroupReceipt group) {
        if (source == null || source.isEmpty() || eventKey == null || eventKey.isEmpty()) {
            throw new IllegalArgumentException("A payment source and event key are required");
        }
        ContentValues entry = newEntry(source, cents, timestamp, "", "", refund);
        ContentValues receipt = new ContentValues(3);
        receipt.put("source", source);
        receipt.put("event_key", eventKey);
        receipt.put("is_refund", refund);

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long receiptId = db.insertWithOnConflict("captured_events", null, receipt,
                    SQLiteDatabase.CONFLICT_IGNORE);
            boolean duplicate = receiptId == -1 || (group != null && group.matchOrRemember(db, receipt));
            long id = duplicate ? -1 : db.insertOrThrow("entries", null, entry);
            if (id > 0 && receiptToken != null) NotificationNotes.register(db, id, receiptToken, false);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    public long addManual(long cents, String category, String note, long timestamp) {
        return addManual(cents, category, note, timestamp, false);
    }

    public long addManual(long cents, String category, String note, long timestamp, boolean refund) {
        return addManual(cents, category, note, timestamp, refund, false, 0);
    }

    public long addManual(long cents, String category, String note, long timestamp,
                          boolean refund, boolean income, long quickNoteId) {
        ContentValues entry = newEntry("手动", cents, timestamp, category, note, refund);
        entry.put("is_income", income);
        if (quickNoteId > 0) entry.put("quick_note_id", quickNoteId);
        return getWritableDatabase().insertOrThrow("entries", null, entry);
    }

    public boolean save(long id, long cents, String category, String note) {
        return save(id, cents, category, note, 0);
    }

    public boolean save(long id, long cents, String category, String note, long quickNoteId) {
        ContentValues fields = editableFields(cents, category, note);
        if (quickNoteId > 0) fields.put("quick_note_id", quickNoteId);
        else fields.putNull("quick_note_id");
        return getWritableDatabase().update("entries", fields,
                "id = ?", new String[]{Long.toString(id)}) == 1;
    }

    public void delete(long id) {
        getWritableDatabase().delete("entries", "id = ?", new String[]{Long.toString(id)});
    }

    public Entry get(long id) {
        try (Cursor cursor = getReadableDatabase().query("entries", ENTRY_COLUMNS,
                "id = ?", new String[]{Long.toString(id)}, null, null, null)) {
            return cursor.moveToFirst() ? readEntry(cursor) : null;
        }
    }

    Entry getFromReminder(long id, String receiptToken) {
        if (id <= 0 || receiptToken == null || receiptToken.isEmpty()) return null;
        String match = "id = ? AND EXISTS (SELECT 1 FROM notification_note_actions "
                + "WHERE entry_id = entries.id AND token = ?)";
        try (Cursor cursor = getReadableDatabase().query("entries", ENTRY_COLUMNS, match,
                new String[]{Long.toString(id), receiptToken},
                null, null, null)) {
            return cursor.moveToFirst() ? readEntry(cursor) : null;
        }
    }

    public List<Entry> month(int year, int month1Based) {
        YearMonth month = YearMonth.of(year, month1Based);
        return range(month.atDay(1), month.plusMonths(1).atDay(1));
    }

    public List<Entry> range(LocalDate startInclusive, LocalDate endExclusive) {
        ZoneId zone = ZoneId.systemDefault();
        long start = startInclusive.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = endExclusive.atStartOfDay(zone).toInstant().toEpochMilli();
        List<Entry> entries = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("entries", ENTRY_COLUMNS,
                "occurred_at >= ? AND occurred_at < ?",
                new String[]{Long.toString(start), Long.toString(end)}, null, null,
                "occurred_at DESC, id DESC")) {
            while (cursor.moveToNext()) {
                entries.add(readEntry(cursor));
            }
        }
        return entries;
    }

    private static Entry readEntry(Cursor cursor) {
        return new Entry(cursor.getLong(0), cursor.getString(1), cursor.getLong(2),
                cursor.getLong(3), cursor.getString(4), cursor.getString(5), cursor.getInt(6) != 0,
                cursor.getInt(7) != 0, cursor.isNull(8) ? 0 : cursor.getLong(8));
    }

    private static ContentValues newEntry(String source, long cents, long timestamp,
                                          String category, String note, boolean refund) {
        ContentValues values = editableFields(cents, category, note);
        values.put("source", source);
        values.put("occurred_at", timestamp);
        values.put("is_refund", refund);
        return values;
    }

    private static ContentValues editableFields(long cents, String category, String note) {
        if (cents <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        ContentValues values = new ContentValues();
        values.put("cents", cents);
        values.put("category", category == null ? "" : category.trim());
        values.put("note", note == null ? "" : note.trim());
        return values;
    }
}
