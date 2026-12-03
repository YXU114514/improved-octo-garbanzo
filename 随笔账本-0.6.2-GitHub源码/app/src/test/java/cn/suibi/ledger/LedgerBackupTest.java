package cn.suibi.ledger;

import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class LedgerBackupTest {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 16);
    private static final YearMonth MONTH = YearMonth.from(DAY);
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final long TIME = DAY.atStartOfDay(ZONE).toInstant().toEpochMilli();

    private static byte[] export(Store store, int expectedEntries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertEquals(expectedEntries, LedgerBackup.write(store, bytes));
        return bytes.toByteArray();
    }

    private static int restore(Store store, byte[] bytes) throws IOException {
        return LedgerBackup.restore(store, new ByteArrayInputStream(bytes));
    }

    @Test public void fullTransferRetainsDuplicatePurchasesEmptyPresetsBudgetsAndDeletedReceiptKeys()
            throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        byte[] source;
        long preset;
        try (Store oldPhone = new Store(context)) {
            SQLiteDatabase old = oldPhone.getWritableDatabase();
            old.delete("quick_notes", null, null);
            QuickNotes.save(old, QuickNotes.EXPENSE, 0, "先添加", "");
            preset = QuickNotes.save(old, QuickNotes.EXPENSE, 0, "早饭", "餐饮");
            oldPhone.addManual(690, "餐饮", "早饭\n豆浆☕", TIME, false, false, preset);
            oldPhone.addManual(690, "餐饮", "早饭\n豆浆☕", TIME, false, false, preset);
            oldPhone.addManual(Long.MAX_VALUE, "工资", "工资", TIME, false, true, 0);
            oldPhone.capture("微信支付", "001", 1990, TIME, false, "source-token");
            oldPhone.capture("微信支付", "001", 299, TIME, true);
            long removed = oldPhone.capture("支付宝", "同额-已删除", 1990, TIME);
            oldPhone.delete(removed);
            BudgetPlan.setTotal(oldPhone, MONTH, 80000);
            BudgetPlan.saveCategory(oldPhone, MONTH, null, "餐饮", 20000);
            BudgetPlan.setTotal(oldPhone, MONTH.minusMonths(10), 12345);
            source = export(oldPhone, 5);
        }
        assertTrue(context.deleteDatabase("ledger.db"));
        try (Store newPhone = new Store(context)) {
            long previous = newPhone.capture("支付宝", "new", 1, TIME, false, "local-token");
            assertEquals(1, previous); // Same numeric id as the first source entry.
            long highWater = newPhone.addManual(123, "", "deleted high-water id", TIME);
            newPhone.delete(highWater);
            assertEquals(5, restore(newPhone, source));
            List<Store.Entry> entries = newPhone.month(2026, 11);
            assertEquals(5, entries.size());
            for (Store.Entry entry : entries) assertTrue(entry.id > highWater);
            assertNull(newPhone.get(previous));
            assertNull(newPhone.getFromReminder(previous, "local-token"));
            assertEquals(0, DatabaseUtils.queryNumEntries(newPhone.getReadableDatabase(), "notification_note_actions"));
            assertTrue(entries.get(0).refund);
            assertEquals("微信支付", entries.get(1).source);
            assertEquals("", entries.get(1).note);
            assertEquals("", entries.get(1).category);
            assertTrue(entries.get(2).income);
            assertEquals(Long.MAX_VALUE, entries.get(2).cents);
            for (int i = 3; i <= 4; i++) {
                assertEquals(690, entries.get(i).cents);
                assertEquals("早饭\n豆浆☕", entries.get(i).note);
                assertEquals(preset, entries.get(i).quickNoteId);
            }
            List<QuickNotes.Item> order = QuickNotes.ranked(newPhone.getReadableDatabase(), QuickNotes.EXPENSE, DAY, ZONE);
            assertEquals(2, order.size());
            assertEquals("早饭", order.get(0).label);
            assertEquals("先添加", order.get(1).label);
            assertTrue(QuickNotes.ranked(newPhone.getReadableDatabase(), QuickNotes.REFUND, DAY, ZONE).isEmpty());
            assertTrue(QuickNotes.ranked(newPhone.getReadableDatabase(), QuickNotes.INCOME, DAY, ZONE).isEmpty());
            assertEquals(80000, BudgetPlan.load(newPhone, MONTH).totalLimit);
            assertEquals(Long.valueOf(20000), BudgetPlan.load(newPhone, MONTH).limits.get("餐饮"));
            assertEquals(12345, BudgetPlan.load(newPhone, MONTH.minusMonths(10)).totalLimit);
            assertEquals(-1, newPhone.capture("支付宝", "同额-已删除", 1990, TIME));
            assertEquals(-1, newPhone.capture("微信支付", "001", 1990, TIME));
            assertEquals(-1, newPhone.capture("微信支付", "001", 299, TIME, true));
            assertArrayEquals(source, export(newPhone, 5));
            assertEquals(5, restore(newPhone, source));
            assertArrayEquals(source, export(newPhone, 5));
            for (Store.Entry removed : entries) assertNull(newPhone.get(removed.id));
        }
    }

    @Test public void malformedSnapshotsLeaveAllTablesSequencesAndActiveReceiptUntouched() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context)) {
            byte[] empty = export(store, 0);
            long active = store.capture("微信支付", "pending", 1499, TIME, false, "still-valid");
            BudgetPlan.setTotal(store, MONTH, 9900);
            byte[] original = export(store, 1);
            byte[] badHash = empty.clone();
            badHash[badHash.length - 1] ^= 1;
            byte[] futureVersion = empty.clone();
            futureVersion[11] = 2;
            byte[] negativeCount = empty.clone();
            negativeCount[12] = (byte) 0xff;
            byte[] impossibleLength = empty.clone();
            // Header, quick-note count, first id and kind precede its label length.
            impossibleLength[32] = 0x7f;
            // This file has a correct digest but refers to a quick note absent from its snapshot.
            long dangling = store.addManual(1, "", "", TIME, false, false, 99000);
            byte[] invalidLink = export(store, 2);
            store.delete(dangling);
            for (byte[] invalid : new byte[][]{new byte[0], new byte[14], futureVersion, negativeCount,
                    impossibleLength, Arrays.copyOf(empty, empty.length - 3),
                    Arrays.copyOf(empty, empty.length + 1), badHash, invalidLink}) {
                assertThrows(IOException.class, () -> restore(store, invalid));
                assertArrayEquals(original, export(store, 1));
                assertNotNull(store.getFromReminder(active, "still-valid"));
            }
            assertEquals(dangling + 1, store.addManual(1, "", "", TIME));
        }
    }

    @Test public void fullyEmptySnapshotRestoresEmptyTablesWithoutReseedingDefaults() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context)) {
            store.getWritableDatabase().delete("quick_notes", null, null);
            byte[] none = export(store, 0);
            QuickNotes.save(store.getWritableDatabase(), QuickNotes.EXPENSE, 0, "外卖", "餐饮");
            BudgetPlan.setTotal(store, MONTH, 300);
            store.capture("支付宝", "new", 200, TIME);
            assertEquals(0, restore(store, none));
            assertArrayEquals(none, export(store, 0));
        }
    }

    @Test public void captureDuringExportDoesNotSplitItsEntryFromItsReceiptKey() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context); Store listener = new Store(context)) {
            char[] noteChars = new char[250];
            Arrays.fill(noteChars, '账');
            String note = new String(noteChars);
            for (int i = 0; i < 16; i++) store.addManual(100, "", note, TIME);
            listener.getWritableDatabase();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CountDownLatch writing = new CountDownLatch(1), attemptingCapture = new CountDownLatch(1);
            ExecutorService worker = Executors.newSingleThreadExecutor();
            Future<Long> capture = worker.submit(() -> {
                writing.await();
                attemptingCapture.countDown();
                return listener.capture("微信支付", "new-arrival", 2300, TIME);
            });
            OutputStream output = new FilterOutputStream(bytes) {
                @Override public void write(byte[] b, int off, int len) throws IOException {
                    writing.countDown();
                    try {
                        assertTrue(attemptingCapture.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        throw new IOException(interrupted);
                    }
                    out.write(b, off, len);
                }
            };
            try {
                assertEquals(16, LedgerBackup.write(store, output));
                assertTrue(capture.get(5, TimeUnit.SECONDS) > 0);
            } finally {
                worker.shutdownNow();
            }
            assertEquals(17, store.month(2026, 11).size());
            assertEquals(16, restore(store, bytes.toByteArray()));
            assertEquals(note, store.month(2026, 11).get(0).note);
            assertTrue(store.capture("微信支付", "new-arrival", 2300, TIME) > 0);
        }
    }
}
