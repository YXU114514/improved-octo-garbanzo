package cn.suibi.ledger;

import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.YearMonth;
import java.util.Collections;

/** Portable, unencrypted ledger snapshot. Stream ownership stays with the caller. */
final class LedgerBackup {
    private static final long MAGIC = 0x535549424942414BL; // SUIBIBAK
    private static final int VERSION = 1;
    // Normal UI strings are at most 300 characters. Bound allocations from untrusted length fields.
    private static final int MAX_TEXT_BYTES = 4 * 1024 * 1024;

    private enum Field { TEXT, REQUIRED_TEXT, MONTH, INTEGER, POSITIVE, LINK }

    // Order, field types and ordering of rows make up format v1. Entry IDs are device-local.
    private enum Table {
        QUICK("quick_notes", "id,kind,label,category", "id",
                Field.POSITIVE, Field.INTEGER, Field.REQUIRED_TEXT, Field.TEXT),
        ENTRIES("entries", "source,cents,occurred_at,category,note,is_refund,is_income,quick_note_id", "id",
                Field.REQUIRED_TEXT, Field.POSITIVE, Field.INTEGER, Field.TEXT, Field.TEXT,
                Field.INTEGER, Field.INTEGER, Field.LINK),
        EVENTS("captured_events", "source,event_key,is_refund", "source,event_key,is_refund",
                Field.REQUIRED_TEXT, Field.REQUIRED_TEXT, Field.INTEGER),
        BUDGETS("monthly_budgets", "month,category,cents", "month,category",
                Field.MONTH, Field.TEXT, Field.POSITIVE);

        final String name, columns, order;
        final Field[] fields;

        Table(String name, String columns, String order, Field... fields) {
            this.name = name;
            this.columns = columns;
            this.order = order;
            this.fields = fields;
        }
    }

    static int restore(Store store, InputStream input) throws IOException {
        // Stage the provider's stream inside the app's private database directory without a write lock.
        SQLiteDatabase db = store.getWritableDatabase();
        File cache = File.createTempFile("suibi-restore-", ".tmp", new File(db.getPath()).getParentFile());
        try {
            Files.copy(input, cache.toPath(), StandardCopyOption.REPLACE_EXISTING);
            try (InputStream local = new FileInputStream(cache)) {
                return restoreSnapshot(db, local);
            }
        } finally {
            cache.delete();
        }
    }

    static int write(Store store, OutputStream output) throws IOException {
        SQLiteDatabase db = store.getReadableDatabase();
        MessageDigest hash = sha256();
        DigestOutputStream checked = new DigestOutputStream(new BufferedOutputStream(output), hash);
        DataOutputStream out = new DataOutputStream(checked);
        int entries = 0;
        db.beginTransactionNonExclusive();
        try {
            out.writeLong(MAGIC);
            out.writeInt(VERSION);
            for (Table table : Table.values()) {
                try (Cursor row = db.rawQuery("SELECT " + table.columns + " FROM " + table.name
                        + " ORDER BY " + table.order, null)) {
                    int count = row.getCount();
                    out.writeInt(count);
                    if (table == Table.ENTRIES) entries = count;
                    while (row.moveToNext()) {
                        for (int col = 0; col < table.fields.length; col++) {
                            Field field = table.fields[col];
                            if (isText(field)) {
                                byte[] data = row.getString(col).getBytes(StandardCharsets.UTF_8);
                                checkLength(data.length);
                                out.writeInt(data.length);
                                out.write(data);
                            } else {
                                // Zero is the on-disk representation of an unlinked quick note.
                                out.writeLong(row.isNull(col) ? 0 : row.getLong(col));
                            }
                        }
                    }
                }
            }
            checked.on(false);
            out.write(hash.digest());
            out.flush();
            db.setTransactionSuccessful();
            return entries;
        } finally {
            db.endTransaction();
        }
    }

    private static int restoreSnapshot(SQLiteDatabase db, InputStream input) throws IOException {
        MessageDigest hash = sha256();
        DigestInputStream checked = new DigestInputStream(new BufferedInputStream(input), hash);
        DataInputStream in = new DataInputStream(checked);
        if (in.readLong() != MAGIC) throw new IOException("请选择随笔账本导出的备份文件");
        if (in.readInt() != VERSION) throw new IOException("当前版本无法读取这个版本的备份");
        int entries = 0;
        db.beginTransaction();
        try {
            db.delete("notification_note_actions", null, null);
            // Keep sqlite_sequence. Old reminders must never point to any restored expense.
            for (Table table : Table.values()) db.delete(table.name, null, null);
            for (Table table : Table.values()) {
                int count = in.readInt();
                if (count < 0) throw new IOException("备份中的记录数量无效");
                if (table == Table.ENTRIES) entries = count;
                String slots = String.join(",", Collections.nCopies(table.fields.length, "?"));
                try (SQLiteStatement insert = db.compileStatement("INSERT INTO " + table.name + " ("
                        + table.columns + ") VALUES (" + slots + ")")) {
                    for (int i = 0; i < count; i++) {
                        for (int col = 0; col < table.fields.length; col++) {
                            readField(in, insert, col + 1, table.fields[col]);
                        }
                        insert.executeInsert();
                    }
                }
            }
            checked.on(false);
            byte[] expected = new byte[32];
            in.readFully(expected);
            if (!MessageDigest.isEqual(hash.digest(), expected) || in.read() != -1) {
                throw new IOException("备份文件校验失败");
            }
            try (Cursor broken = db.rawQuery("SELECT 1 FROM entries e LEFT JOIN quick_notes q "
                    + "ON q.id=e.quick_note_id WHERE e.quick_note_id IS NOT NULL AND q.id IS NULL LIMIT 1", null)) {
                if (broken.moveToFirst()) throw new IOException("备份中的账单引用了缺失的快捷备注");
            }
            db.setTransactionSuccessful();
            return entries;
        } catch (SQLiteConstraintException invalid) {
            throw new IOException("备份中的记录重复或字段无效", invalid);
        } finally {
            db.endTransaction();
        }
    }

    private static boolean isText(Field field) {
        return field == Field.TEXT || field == Field.REQUIRED_TEXT || field == Field.MONTH;
    }

    private static void checkLength(int length) throws IOException {
        if (length < 0 || length > MAX_TEXT_BYTES) throw new IOException("备份中的文字长度无效");
    }

    private static void readField(DataInputStream in, SQLiteStatement statement, int index, Field field)
            throws IOException {
        if (isText(field)) {
            int length = in.readInt();
            checkLength(length);
            byte[] data = new byte[length];
            in.readFully(data);
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            if (field == Field.REQUIRED_TEXT && text.isEmpty()) throw new IOException("备份缺少必填文字");
            if (field == Field.MONTH) {
                try {
                    if (!YearMonth.parse(text).toString().equals(text)) throw new IOException("备份中的预算月份无效");
                } catch (DateTimeException invalid) {
                    throw new IOException("备份中的预算月份无效", invalid);
                }
            }
            statement.bindString(index, text);
        } else {
            long value = in.readLong();
            if ((field == Field.POSITIVE && value <= 0) || (field == Field.LINK && value < 0)) {
                throw new IOException("备份中的数值无效");
            }
            if (field == Field.LINK && value == 0) statement.bindNull(index);
            else statement.bindLong(index, value);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
