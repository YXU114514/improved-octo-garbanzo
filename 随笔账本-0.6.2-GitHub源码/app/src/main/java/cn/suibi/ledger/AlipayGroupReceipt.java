package cn.suibi.ledger;

import android.app.Notification;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.service.notification.StatusBarNotification;

/** Pairs two presentations of the same single debit, without coalescing separate child notifications. */
final class AlipayGroupReceipt {
    private final String fingerprint;
    private final boolean summary;

    private AlipayGroupReceipt(String fingerprint, boolean summary) {
        this.fingerprint = fingerprint;
        this.summary = summary;
    }

    static AlipayGroupReceipt from(StatusBarNotification posted, ReceiptNotification receipt) {
        if (!posted.isGroup() || !PaymentParser.ALIPAY.equals(posted.getPackageName())) return null;
        String debit = ReceiptNotification.alipayDebitText(receipt.title, receipt.body);
        if (debit.isEmpty()) return null;
        // The receipt signature retains merchant/order details, and the clock is never rounded.
        String signature = posted.getGroupKey() + "\n" + receipt.eventTime + "\n" + debit;
        boolean summary = (posted.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        return new AlipayGroupReceipt(PaymentParser.digest(signature), summary);
    }

    boolean matchOrRemember(SQLiteDatabase db, ContentValues receipt) {
        String prefix = "alipay-group/" + fingerprint;
        String opposite = prefix + (summary ? "/child/" : "/summary/");
        String source = receipt.getAsString("source");
        try (Cursor row = db.rawQuery("SELECT event_key FROM captured_events WHERE source=? "
                + "AND is_refund=0 AND event_key GLOB ? ORDER BY event_key LIMIT 1",
                new String[]{source, opposite + "*"})) {
            if (row.moveToFirst()) {
                db.delete("captured_events", "source=? AND is_refund=0 AND event_key=?",
                        new String[]{source, row.getString(0)});
                return true;
            }
        }
        // Individual keys remain permanent. Only this extra, one-use pairing key is consumed.
        ContentValues marker = new ContentValues(receipt);
        marker.put("event_key", prefix + (summary ? "/summary/" : "/child/") + receipt.getAsString("event_key"));
        db.insertOrThrow("captured_events", null, marker);
        return false;
    }
}
