package cn.suibi.ledger;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PaymentListener extends NotificationListenerService {
    static final String CHANNEL = "payment_notes";
    private final ExecutorService saves = Executors.newSingleThreadExecutor();

    public static void ensureChannel(Context context) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "付款记账提醒",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("微信或支付宝付款、退款到账后，点提醒填写备注");
        channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification posted) {
        if (posted != null && getPackageName().equals(posted.getPackageName())
                && "diagnostics:reminder".equals(posted.getTag()) && posted.getId() == 0) {
            Notification n = posted.getNotification();
            if (n != null && n.extras != null) CaptureStatus.probeObserved(n.extras.getLong("testProbe", 0));
            return;
        }
        inspect(posted, false);
    }

    @Override public void onCreate() {
        super.onCreate();
        CaptureStatus.serviceStarted();
    }

    @Override public IBinder onBind(Intent intent) {
        IBinder binder = super.onBind(intent);
        if (binder != null) CaptureStatus.serviceBound();
        return binder;
    }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        CaptureStatus.connected(this);
        checkRecent();
    }

    @Override public void onListenerDisconnected() {
        super.onListenerDisconnected();
        CaptureStatus.disconnected(this);
        CaptureStatus.reconnectIfNeeded(this);
    }

    String checkRecent() {
        StatusBarNotification[] active;
        try {
            active = getActiveNotifications();
        } catch (SecurityException disconnectedDuringQuery) {
            return "系统暂时不允许读取通知栏，请查看监听连接状态。";
        }
        return inspectRecent(active, System.currentTimeMillis());
    }

    String inspectRecent(StatusBarNotification[] active, long now) {
        if (active == null) return "系统未返回通知列表，请查看监听连接状态。";
        Arrays.sort(active, Comparator.comparingLong(StatusBarNotification::getPostTime));
        long cutoff = now - TimeUnit.HOURS.toMillis(24);
        int alipay = 0;
        int wechat = 0;
        for (StatusBarNotification posted : active) {
            if (posted.getPostTime() < cutoff) continue;
            String pkg = posted.getPackageName();
            if (PaymentParser.ALIPAY.equals(pkg)) alipay++;
            else if (PaymentParser.WECHAT.equals(pkg)) wechat++;
            else continue;
            inspect(posted, true);
        }
        return "近 24 小时仍在通知栏、账本可读取的通知：支付宝 " + alipay + " 条，微信 " + wechat + " 条。";
    }

    private void inspect(StatusBarNotification posted, boolean rescan) {
        if (posted == null) return;
        String pkg = posted.getPackageName();
        if (!PaymentParser.WECHAT.equals(pkg) && !PaymentParser.ALIPAY.equals(pkg)) return;
        long postedAt = posted.getPostTime();
        ReceiptNotification receipt = ReceiptNotification.read(pkg, posted.getNotification(), postedAt);
        if (receipt.skipReason != null) {
            CaptureStatus.record(this, pkg, postedAt, receipt.skipReason, false);
            return;
        }
        PaymentParser.Payment payment = PaymentParser.parse(pkg, receipt.title, receipt.body);
        if (payment == null) {
            boolean probableReceipt = PaymentParser.looksLikeReceipt(pkg, receipt.title, receipt.body);
            CaptureStatus.record(this, pkg, postedAt, probableReceipt
                    ? "收到交易凭证，未能确定金额" : "收到通知，未识别为付款或已到账退款", probableReceipt);
            return;
        }
        String eventKey = payment.eventKey(posted.getKey(), receipt.eventTime);
        long receiptTime = receipt.eventTime;
        String source = payment.source;
        long cents = payment.cents;
        boolean refund = payment.refund;
        AlipayGroupReceipt group = refund ? null : AlipayGroupReceipt.from(posted, receipt);
        boolean alert = !rescan || postedAt >= System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(2);
        saves.execute(() -> {
            String outcome = saveAndNotify(source, eventKey, cents, receiptTime, refund, alert, group);
            CaptureStatus.record(this, pkg, postedAt, outcome, true);
        });
    }

    private String saveAndNotify(String source, String eventKey, long cents, long receiptTime, boolean refund,
                                 boolean alert, AlipayGroupReceipt group) {
        long id;
        String token = alert && !refund ? UUID.randomUUID().toString() : null;
        try (Store store = new Store(this)) {
            id = store.capture(source, eventKey, cents, receiptTime, refund, token, group);
        }
        if (id < 0) return refund ? "已处理过这笔退款" : "已处理过这笔付款";
        new Handler(Looper.getMainLooper()).post(Store.changes::notifyChanged);
        if (!alert) return "已从通知栏补记，见账本明细";
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return "已入账，系统未允许发送提醒";
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return "已入账，应用提醒已关闭";
        ensureChannel(this);
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE)
            return "已入账，付款提醒频道已关闭";
        try (Store store = new Store(this)) {
            NotificationNotes.post(this, store, id, token);
        }
        return "已入账，已向系统发送记账提醒";
    }

    @Override
    public void onDestroy() {
        CaptureStatus.disconnected(this);
        saves.shutdown();
        super.onDestroy();
    }
}
