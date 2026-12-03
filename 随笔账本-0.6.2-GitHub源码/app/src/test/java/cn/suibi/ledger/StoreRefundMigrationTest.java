package cn.suibi.ledger;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class StoreRefundMigrationTest {
    private static final long WHEN = LocalDate.of(2026, 11, 15)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();

    @Test public void upgradesRealVersionOneFileAndPreservesDeletedNotificationKeys() {
        Context context = RuntimeEnvironment.getApplication();
        // Reproduce the released v1 schema, independently of the fresh-v2 creation path.
        try (SQLiteDatabase legacy = context.openOrCreateDatabase("ledger.db", Context.MODE_PRIVATE, null)) {
            legacy.execSQL("CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "source TEXT NOT NULL, cents INTEGER NOT NULL CHECK(cents > 0), "
                    + "occurred_at INTEGER NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL)");
            legacy.execSQL("CREATE INDEX entries_by_time ON entries(occurred_at, id)");
            legacy.execSQL("CREATE TABLE captured_events (source TEXT NOT NULL, event_key TEXT NOT NULL, "
                    + "PRIMARY KEY(source, event_key))");
            legacy.execSQL("INSERT INTO entries VALUES (1, '微信支付', 2825, ?, '餐饮', '午饭')",
                    new Object[]{WHEN});
            legacy.execSQL("INSERT INTO entries VALUES (2, '微信支付', 800, ?, '', '')", new Object[]{WHEN});
            legacy.execSQL("INSERT INTO captured_events VALUES ('微信支付', 'kept'), ('微信支付', 'removed')");
            legacy.execSQL("DELETE FROM entries WHERE id = 2");
            legacy.setVersion(1);
        }
        try (Store store = new Store(context)) {
            assertEquals(4, store.getReadableDatabase().getVersion());
            Store.Entry old = store.get(1);
            assertFalse(old.refund);
            assertFalse(old.income);
            assertEquals(0, old.quickNoteId);
            assertEquals(2825, old.cents);
            assertEquals(WHEN, old.timestamp);
            assertEquals("餐饮", old.category);
            assertEquals("午饭", old.note);
            assertNull(store.get(2));
            assertEquals(-1, store.capture("微信支付", "kept", 2825, WHEN));
            assertEquals(-1, store.capture("微信支付", "removed", 800, WHEN));
            long refund = store.capture("微信支付", "kept", 350, WHEN + 1, true);
            assertTrue(refund > 2);
            assertTrue(store.get(refund).refund);
            assertEquals(2, store.month(2026, 11).size());
        }
    }

    @Test public void distinctPartialRefundsPersistAndEditingPreservesDirection() {
        Context context = RuntimeEnvironment.getApplication();
        long payment, firstRefund, secondRefund;
        try (Store store = new Store(context)) {
            payment = store.capture("支付宝", "event-1", 5000, WHEN);
            firstRefund = store.capture("支付宝", "event-1", 700, WHEN + 1, true);
            secondRefund = store.capture("支付宝", "event-2", 700, WHEN + 2, true);
            assertTrue(payment > 0 && firstRefund != payment && secondRefund != firstRefund);
            assertEquals(-1, store.capture("支付宝", "event-1", 700, WHEN + 1, true));
            assertTrue(store.save(firstRefund, 650, "购物", "第一件退货"));
        }
        try (Store reopened = new Store(context)) {
            List<Store.Entry> all = reopened.month(2026, 11);
            assertEquals(3, all.size());
            assertEquals(secondRefund, all.get(0).id);
            assertTrue(all.get(0).refund);
            assertEquals(700, all.get(0).cents);
            assertEquals(firstRefund, all.get(1).id);
            assertTrue(all.get(1).refund);
            assertEquals(650, all.get(1).cents);
            assertEquals("第一件退货", all.get(1).note);
            assertEquals("购物", all.get(1).category);
            assertEquals(payment, all.get(2).id);
            assertFalse(all.get(2).refund);
            reopened.delete(secondRefund);
            assertEquals(-1, reopened.capture("支付宝", "event-2", 700, WHEN + 2, true));
        }
    }

    @Test public void upgradesRefundReleaseWithoutChangingItsRecordsOrReceiptIdentities() {
        Context context = RuntimeEnvironment.getApplication();
        try (SQLiteDatabase old = context.openOrCreateDatabase("ledger.db", Context.MODE_PRIVATE, null)) {
            String refund = "is_refund INTEGER NOT NULL DEFAULT 0 CHECK(is_refund IN (0,1))";
            old.execSQL("CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT, source TEXT NOT NULL, "
                    + "cents INTEGER NOT NULL CHECK(cents > 0), occurred_at INTEGER NOT NULL, "
                    + "category TEXT NOT NULL, note TEXT NOT NULL, " + refund + ")");
            old.execSQL("CREATE INDEX entries_by_time ON entries(occurred_at, id)");
            old.execSQL("CREATE TABLE captured_events (source TEXT NOT NULL, event_key TEXT NOT NULL, "
                    + refund + ", PRIMARY KEY(source, event_key, is_refund))");
            old.execSQL("INSERT INTO entries VALUES (9, '支付宝', 1900, ?, '交通', '退票', 1)",
                    new Object[]{WHEN});
            old.execSQL("INSERT INTO captured_events VALUES ('支付宝','old-refund',1)");
            old.setVersion(2);
        }
        try (Store upgraded = new Store(context)) {
            Store.Entry old = upgraded.get(9);
            assertEquals("退票", old.note);
            assertEquals(1900, old.cents);
            assertTrue(old.refund);
            assertFalse(old.income);
            assertEquals(-1, upgraded.capture("支付宝", "old-refund", 1900, WHEN, true));
            assertEquals(4, upgraded.getReadableDatabase().getVersion());
            assertTrue(BudgetPlan.categories(upgraded).isEmpty());
            assertFalse(QuickNotes.ranked(upgraded.getReadableDatabase(), QuickNotes.REFUND,
                    LocalDate.now(), ZoneId.systemDefault()).isEmpty());
        }
    }

    @Test public void manualRefundsUsePositiveAmountsAndOldOverloadsStillRepresentSpending() {
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            long refund = store.addManual(100, "餐饮", "退餐", WHEN, true);
            long paid = store.addManual(200, "餐饮", "晚饭", WHEN);
            assertTrue(store.get(refund).refund);
            assertFalse(store.get(paid).refund);
            assertFalse(new Store.Entry(paid, "手动", 200, WHEN, "餐饮", "晚饭").refund);
            assertThrows(IllegalArgumentException.class, () -> store.addManual(-100, "", "", WHEN, true));
            assertThrows(IllegalArgumentException.class, () -> store.capture("支付宝", "x", 0, WHEN, true));
            assertThrows(IllegalArgumentException.class, () -> store.save(refund, -1, "", ""));
            assertEquals(100, store.get(refund).cents);
        }
    }
}
