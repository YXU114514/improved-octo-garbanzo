package cn.suibi.ledger;

import android.app.Application;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ComponentName;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.os.Process;
import android.service.notification.StatusBarNotification;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NotificationNotesTest {
    private Application app;
    private Store store;
    private NotificationManager manager;

    @Before public void start() {
        app = RuntimeEnvironment.getApplication();
        store = new Store(app);
        manager = app.getSystemService(NotificationManager.class);
        PaymentListener.ensureChannel(app);
    }

    @After public void close() { store.close(); }

    @Test public void twoRealPaymentRemindersRankApplyUndoAndRotateIndependently() throws Exception {
        long now = System.currentTimeMillis();
        long old = LocalDate.now().minusDays(10).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        for (int i = 0; i < 4; i++) store.addManual(100, "居家", "买菜", old);
        store.addManual(100, "交通", "交通", now);
        store.addManual(100, "交通", "交通", now);
        long last = store.addManual(100, "餐饮", "午饭", now);
        long a = last + 1, b = last + 2;
        assertFalse(app.getPackageManager().getReceiverInfo(new ComponentName(app, NotificationNotes.class), 0).exported);
        // Robolectric does not dispatch an explicit broadcast to a manifest receiver without filters.
        NotificationNotes receiver = new NotificationNotes();
        IntentFilter filter = new IntentFilter();
        filter.addAction("cn.suibi.ledger.APPLY_QUICK_NOTE");
        filter.addAction("cn.suibi.ledger.UNDO_QUICK_NOTE");
        filter.addDataScheme("suibi");
        app.registerReceiver(receiver, filter, null, null, android.content.Context.RECEIVER_NOT_EXPORTED);
        ServiceController<PaymentListener> service = Robolectric.buildService(PaymentListener.class).create();
        try {
            emit(service.get(), 71, now, "付款成功28.50元");
            emit(service.get(), 72, now + 1, "付款成功36.00元");
            until(() -> reminder(a) != null && reminder(b) != null);
            Notification first = reminder(a), second = reminder(b);
            assertEquals("交通", first.actions[0].title);
            assertEquals("午饭", first.actions[1].title);
            assertEquals("更多", first.actions[2].title);
            assertEquals(first.contentIntent, first.actions[2].actionIntent);
            assertNotEquals(first.actions[0].actionIntent, second.actions[0].actionIntent);
            assertEquals(Notification.VISIBILITY_PRIVATE, first.visibility);
            assertNull(first.publicVersion.actions);
            assertFalse(first.publicVersion.extras.toString().contains("28.50"));
            assertFalse(first.publicVersion.extras.toString().contains("交通"));
            String firstToken = token(first);
            assertNotNull(store.getFromReminder(a, firstToken));
            assertNull(store.getFromReminder(b, firstToken));
            first.actions[0].actionIntent.send();
            until(() -> "撤销".contentEquals(reminder(a).actions[0].title));
            Store.Entry applied = store.get(a);
            assertEquals("交通", applied.note);
            assertEquals("交通", applied.category);
            assertTrue(applied.quickNoteId > 0);
            assertEquals(2850, applied.cents);
            assertEquals("", store.get(b).note);
            assertNull(store.getFromReminder(a, firstToken));
            Notification undo = reminder(a);
            replay(first.actions[1]);
            assertEquals("交通", store.get(a).note);
            undo.actions[0].actionIntent.send();
            until(() -> "交通".contentEquals(reminder(a).actions[0].title));
            assertEquals("", store.get(a).note);
            assertEquals("", store.get(a).category);
            assertEquals(0, store.get(a).quickNoteId);
            assertNotEquals(firstToken, token(reminder(a)));
            replay(first.actions[0]);
            assertEquals("", store.get(a).note);
            replay(reminder(a).actions[0]);
            replay(undo.actions[0]);
            assertEquals("交通", store.get(a).note);
            assertNotNull(store.getFromReminder(b, token(second)));
        } finally {
            service.destroy();
            app.unregisterReceiver(receiver);
        }
    }

    @Test public void savedInEditorEvenWithIdenticalValuesReplacedOrExpiredCannotBeChanged() {
        long a = issue(false);
        Notification original = reminder(a);
        assertTrue(store.save(a, 100, "", ""));
        replay(original.actions[0]);
        assertEquals("", store.get(a).note);
        assertNull(store.getFromReminder(a, token(original)));

        long b = issue(false);
        replay(reminder(b).actions[0]);
        Notification undo = reminder(b);
        Store.Entry saved = store.get(b);
        assertTrue(store.save(b, saved.cents, saved.category, saved.note, saved.quickNoteId));
        replay(undo.actions[0]);
        assertEquals(saved.note, store.get(b).note);

        long c = issue(false);
        Notification beforeRestore = reminder(c);
        SQLiteDatabase db = store.getWritableDatabase();
        db.delete("notification_note_actions", null, null);
        store.delete(c);
        db.execSQL("INSERT INTO entries(id,source,cents,occurred_at,category,note) VALUES(?, '微信支付',100,1,'','')",
                new Object[]{c});
        replay(beforeRestore.actions[0]);
        assertEquals("", store.get(c).note);
        assertNull(store.getFromReminder(c, token(beforeRestore)));

        long d = issue(false);
        Notification pending = reminder(d);
        assertEquals(Long.MAX_VALUE, DatabaseUtils.longForQuery(db,
                "SELECT expires_at FROM notification_note_actions WHERE entry_id=?", new String[]{"" + d}));
        assertEquals(0, pending.getTimeoutAfter());
        replay(pending.actions[0]);
        Notification expired = reminder(d);
        db.execSQL("UPDATE notification_note_actions SET expires_at=1 WHERE entry_id=?", new Object[]{d});
        replay(expired.actions[0]);
        assertEquals("早餐", store.get(d).note);
        assertNotNull(store.getFromReminder(d, token(expired)));
        assertEquals(TimeUnit.MINUTES.toMillis(10), expired.getTimeoutAfter());
    }

    @Test public void changedPresetLockedDeviceRefundAndEmptySuggestionsKeepCorrectBehavior() {
        long id = issue(false);
        Notification current = reminder(id);
        KeyguardManager lock = app.getSystemService(KeyguardManager.class);
        shadowOf(lock).setIsDeviceLocked(true);
        replay(current.actions[0]);
        assertEquals("", store.get(id).note);
        shadowOf(lock).setIsDeviceLocked(false);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE quick_notes SET label='早饭',category='另一个分类' WHERE kind=0 AND label='早餐'");
        replay(current.actions[0]);
        assertEquals("", store.get(id).note);
        Notification updated = reminder(id);
        assertEquals("早饭", updated.actions[0].title);
        assertNotEquals(token(current), token(updated));
        replay(current.actions[1]);
        assertEquals(token(updated), token(reminder(id)));
        db.execSQL("DELETE FROM quick_notes WHERE kind=0");
        replay(updated.actions[0]);
        assertEquals("", store.get(id).note);
        Notification none = reminder(id);
        assertEquals(1, none.actions.length);
        assertEquals("更多", none.actions[0].title);
        Notification refund = reminder(issue(true));
        assertNull(refund.actions);
        assertNull(token(refund));
        assertEquals(0, refund.getTimeoutAfter());
        assertTrue(store.get(shadowOf(refund.contentIntent).getSavedIntent().getLongExtra("entryId", 0)).refund);
    }

    @Test @Config(sdk = 35) public void modernActionsRequireAuthenticationAndImmutableIntents() {
        Notification receipt = reminder(issue(false));
        for (Notification.Action action : receipt.actions) {
            assertTrue(action.isAuthenticationRequired());
            assertTrue(action.actionIntent.isImmutable());
        }
        assertFalse(receipt.getAllowSystemGeneratedContextualActions());
    }

    @Test public void addingANoteUpdatesTheStandardPrivateNotificationAndEnablesUndo() {
        long id = issue(false);
        Notification before = reminder(id);
        assertStandardReminder(before, "选择用途备注，或点此编辑");
        assertEquals("早餐", before.actions[0].title);
        assertEquals("午饭", before.actions[1].title);
        assertEquals("更多", before.actions[2].title);
        replay(before.actions[0]);
        Notification saved = reminder(id);
        assertStandardReminder(saved, "已添加备注：早餐");
        assertEquals("早餐", store.get(id).note);
        assertEquals("撤销", saved.actions[0].title);
        assertEquals("更多", saved.actions[1].title);
    }

    private void assertStandardReminder(Notification notice, String detail) {
        assertEquals(PaymentListener.CHANNEL, notice.getChannelId());
        assertEquals(R.drawable.ic_receipt, notice.getSmallIcon().getResId());
        assertNull(notice.contentView);
        assertNull(notice.bigContentView);
        assertNull(notice.getLargeIcon());
        assertEquals("微信支付支出 ¥1.00", notice.extras.getCharSequence(Notification.EXTRA_TITLE));
        assertEquals(detail, notice.extras.getCharSequence(Notification.EXTRA_TEXT));
        assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility);
        assertEquals("解锁后查看记账提醒", notice.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT));
        assertNull(notice.publicVersion.bigContentView);
        assertNull(notice.publicVersion.getLargeIcon());
        assertNull(notice.publicVersion.actions);
    }

    @Test public void upgradesVersionThreeWithoutChangingItsExistingRecords() {
        long existing = store.addManual(250, "餐饮", "早餐", System.currentTimeMillis());
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("DROP TRIGGER invalidate_note_after_update");
        db.execSQL("DROP TRIGGER invalidate_note_after_delete");
        db.execSQL("DROP TABLE notification_note_actions");
        db.setVersion(3);
        store.close();
        store = new Store(app);
        assertEquals(4, store.getReadableDatabase().getVersion());
        assertEquals("早餐", store.get(existing).note);
        long id = issue(false);
        assertNotNull(store.getFromReminder(id, token(reminder(id))));
    }

    private void emit(PaymentListener listener, int id, long time, String text) {
        Notification sample = new Notification.Builder(app, "sample").setSmallIcon(R.drawable.ic_receipt)
                .setContentTitle("微信支付").setContentText(text).setWhen(time).build();
        listener.onNotificationPosted(new StatusBarNotification(PaymentParser.WECHAT, PaymentParser.WECHAT,
                id, null, 1, 1, 0, sample, Process.myUserHandle(), time));
    }

    private long issue(boolean refund) {
        String key = UUID.randomUUID().toString();
        String token = refund ? null : UUID.randomUUID().toString();
        long id = store.capture("微信支付", key, 100, System.currentTimeMillis(), refund, token);
        NotificationNotes.post(app, store, id, token);
        return id;
    }

    private Notification reminder(long id) { return shadowOf(manager).getNotification("entry:" + id, 0); }

    private String token(Notification n) {
        return shadowOf(n.contentIntent).getSavedIntent().getStringExtra("receiptToken");
    }

    private void replay(Notification.Action action) {
        Intent intent = shadowOf(action.actionIntent).getSavedIntent();
        NotificationNotes.process(app, intent);
    }

    private static void until(BooleanSupplier ready) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!ready.getAsBoolean() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue(ready.getAsBoolean());
    }
}
