package cn.suibi.ledger;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** One-use actions from the payment reminder, scoped to one recorded payment. */
public final class NotificationNotes extends BroadcastReceiver {
    private static final String TABLE = "notification_note_actions";
    private static final String APPLY = "cn.suibi.ledger.APPLY_QUICK_NOTE";
    private static final String UNDO = "cn.suibi.ledger.UNDO_QUICK_NOTE";
    private static final long UNDO_WINDOW = TimeUnit.MINUTES.toMillis(10);
    private static final ExecutorService WRITES = Executors.newSingleThreadExecutor();

    static void createTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE notification_note_actions (entry_id INTEGER PRIMARY KEY, "
                + "token TEXT NOT NULL, expires_at INTEGER NOT NULL)");
        // Even an editor saving the same text takes ownership from the old reminder.
        for (String operation : new String[]{"UPDATE", "DELETE"}) {
            db.execSQL("CREATE TRIGGER invalidate_note_after_" + operation + " AFTER " + operation
                    + " ON entries BEGIN DELETE FROM notification_note_actions WHERE entry_id = OLD.id; END");
        }
    }

    static void register(SQLiteDatabase db, long id, String token, boolean undo) {
        ContentValues values = new ContentValues();
        values.put("entry_id", id);
        values.put("token", token);
        values.put("expires_at", undo ? System.currentTimeMillis() + UNDO_WINDOW : Long.MAX_VALUE);
        db.replaceOrThrow(TABLE, null, values);
    }

    static void post(Context context, Store store, long id, String token) {
        Store.Entry entry = token == null ? store.get(id) : store.getFromReminder(id, token);
        if (entry == null || token == null && !entry.refund) return;
        boolean saved = entry.quickNoteId > 0;
        Uri.Builder link = new Uri.Builder().scheme("suibi").authority("entry").appendPath("" + id);
        Intent editor = new Intent(context, MainActivity.class).putExtra("entryId", id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (token != null) {
            link.appendPath(token);
            editor.putExtra("receiptToken", token);
        }
        editor.setData(link.build());
        PendingIntent open = PendingIntent.getActivity(context, 0, editor, PendingIntent.FLAG_IMMUTABLE);
        Notification publicVersion = new Notification.Builder(context, PaymentListener.CHANNEL)
                .setSmallIcon(R.drawable.ic_receipt).setContentTitle("随笔账本")
                .setContentText("解锁后查看记账提醒").build();
        String amount = BigDecimal.valueOf(entry.cents, 2).toPlainString();
        String title = entry.source + (entry.refund ? "退款到账 ¥" : "支出 ¥") + amount;
        String detail = entry.refund ? "点此查看退款或填写备注"
                : saved ? "已添加备注：" + entry.note : "选择用途备注，或点此编辑";
        Notification.Builder reminder = new Notification.Builder(context, PaymentListener.CHANNEL)
                .setSmallIcon(R.drawable.ic_receipt)
                .setContentTitle(title).setContentText(detail)
                .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion).setAutoCancel(true).setOnlyAlertOnce(true);
        if (saved) reminder.setTimeoutAfter(UNDO_WINDOW);
        if (Build.VERSION.SDK_INT >= 29) reminder.setAllowSystemGeneratedContextualActions(false);
        if (!entry.refund && !entry.income) {
            if (saved) {
                reminder.addAction(action(context, "撤销", broadcast(context, id, token, null),
                        android.R.drawable.ic_menu_revert));
            } else {
                ZoneId zone = ZoneId.systemDefault();
                List<QuickNotes.Item> ranked = QuickNotes.ranked(store.getReadableDatabase(),
                        QuickNotes.EXPENSE, LocalDate.now(zone), zone);
                for (int i = 0; i < Math.min(2, ranked.size()); i++) {
                    QuickNotes.Item item = ranked.get(i);
                    reminder.addAction(action(context, item.label, broadcast(context, id, token, item),
                            android.R.drawable.ic_menu_edit));
                }
            }
            reminder.addAction(action(context, "更多", open, android.R.drawable.ic_menu_more));
        }
        context.getSystemService(NotificationManager.class).notify("entry:" + id, 0, reminder.build());
    }

    private static Notification.Action action(Context context, String title, PendingIntent intent, int icon) {
        Notification.Action.Builder action = new Notification.Action.Builder(
                Icon.createWithResource(context, icon), title, intent);
        if (Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
        return action.build();
    }

    private static PendingIntent broadcast(Context context, long id, String token, QuickNotes.Item item) {
        Intent action = new Intent(context, NotificationNotes.class).setAction(item == null ? UNDO : APPLY);
        Uri.Builder uri = new Uri.Builder().scheme("suibi").authority("note")
                .appendPath("" + id).appendPath(token);
        if (item != null) {
            uri.appendPath("" + item.id);
            // If a preset is renamed or recategorized after posting, don't save unseen values.
            action.putExtra("label", item.label).putExtra("category", item.category);
        }
        return PendingIntent.getBroadcast(context, 0, action.setData(uri.build()), PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || (!APPLY.equals(intent.getAction()) && !UNDO.equals(intent.getAction()))) return;
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        WRITES.execute(() -> {
            try {
                process(app, intent);
            } finally {
                pending.finish();
            }
        });
    }

    static void process(Context context, Intent intent) {
        if (context.getSystemService(KeyguardManager.class).isDeviceLocked()) return;
        if (!APPLY.equals(intent.getAction()) && !UNDO.equals(intent.getAction())) return;
        Uri uri = intent.getData();
        boolean undo = UNDO.equals(intent.getAction());
        if (uri == null || !"suibi".equals(uri.getScheme()) || !"note".equals(uri.getAuthority())) return;
        List<String> parts = uri.getPathSegments();
        if (parts.size() != (undo ? 2 : 3)) return;
        long id, preset;
        try {
            id = Long.parseLong(parts.get(0));
            preset = undo ? 0 : Long.parseLong(parts.get(2));
        } catch (NumberFormatException invalid) {
            return;
        }
        try (Store store = new Store(context)) {
            String next = change(store, id, parts.get(1), preset, undo,
                    intent.getStringExtra("label"), intent.getStringExtra("category"));
            if (next == null) return;
            try {
                post(context, store, id, next);
            } catch (SecurityException notificationsDisabled) {
                // The write is durable even if the notification permission changed mid-action.
            }
        }
    }

    private static String change(Store store, long id, String token, long preset,
                                 boolean undo, String label, String category) {
        SQLiteDatabase db = store.getWritableDatabase();
        boolean changed;
        String next;
        db.beginTransaction();
        try {
            Store.Entry entry = store.getFromReminder(id, token);
            if (entry == null || entry.refund || entry.income
                    || !("微信支付".equals(entry.source) || "支付宝".equals(entry.source))) return null;
            if (undo) {
                if (entry.quickNoteId <= 0) return null;
                try (Cursor live = db.query(TABLE, new String[]{"entry_id"}, "entry_id = ? AND expires_at > ?",
                        new String[]{"" + id, "" + System.currentTimeMillis()}, null, null, null)) {
                    if (!live.moveToFirst()) return null;
                }
                changed = store.save(id, entry.cents, "", "", 0);
            } else {
                if (preset <= 0 || label == null || category == null || entry.quickNoteId != 0
                        || !entry.note.isEmpty() || !entry.category.isEmpty()) return null;
                try (Cursor found = db.query("quick_notes", new String[]{"id"},
                        "kind = ? AND id = ? AND label = ? AND category = ?",
                        new String[]{"" + QuickNotes.EXPENSE, "" + preset, label, category}, null, null, null)) {
                    changed = found.moveToFirst() && store.save(id, entry.cents, category, label, preset);
                }
            }
            // A changed or removed preset refreshes the two options without editing this payment.
            next = UUID.randomUUID().toString();
            register(db, id, next, changed && !undo);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (changed) new Handler(Looper.getMainLooper()).post(Store.changes::notifyChanged);
        return next;
    }
}
