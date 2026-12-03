package cn.suibi.ledger;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Only stores source, notification time and a short outcome, never the text of a notification. */
public final class CaptureStatus {
    private static volatile PaymentListener listener;
    private static long lastReconnect;
    private static final long WAIT_MS = 15_000;
    // Connection and self-test callbacks run on the main thread, in the UI's process.
    private static long repairDeadline;
    private static String repairResult = "";
    private static String systemStage = "";
    private static long probeDeadline;
    private static long probeToken;
    private static boolean probeReceived;

    static void connected(PaymentListener instance) {
        listener = instance;
        if (repairDeadline != 0 || !repairResult.isEmpty()) {
            repairDeadline = 0;
            repairResult = "已连接。可以发送测试提醒，验证系统能否把通知交给账本。";
        }
    }

    static void disconnected(PaymentListener instance) {
        if (listener == instance) {
            listener = null;
            if (repairDeadline == 0 && !repairResult.isEmpty()) repairResult = "监听连接已断开。";
        }
    }

    static void serviceStarted() {
        if (repairDeadline != 0) systemStage = "系统已启动服务";
    }

    static void serviceBound() {
        if (repairDeadline != 0) systemStage = "系统已调用服务绑定";
    }
    public static boolean isConnected() {
        return listener != null;
    }

    public static boolean hasAccess(Context context) {
        ComponentName component = new ComponentName(context, PaymentListener.class);
        if (Build.VERSION.SDK_INT >= 27) {
            return context.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(component);
        }
        String granted = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        if (granted != null) {
            for (String name : granted.split(":")) {
                if (component.equals(ComponentName.unflattenFromString(name))) return true;
            }
        }
        return false;
    }

    static void reconnectIfNeeded(Context context) {
        if (!isConnected() && !repairPending() && hasAccess(context) &&
                (lastReconnect == 0 || SystemClock.elapsedRealtime() - lastReconnect > 30_000)) {
            reconnect(context);
        }
    }

    public static String reconnect(Context context) {
        if (!hasAccess(context)) return "系统尚未授予本应用通知使用权。";
        PaymentListener active = listener;
        if (active != null) return active.checkRecent();
        lastReconnect = SystemClock.elapsedRealtime();
        try {
            NotificationListenerService.requestRebind(new ComponentName(context, PaymentListener.class));
            return "已请求连接，正在等待系统确认。";
        } catch (SecurityException rejected) {
            repairResult = "系统拒绝了连接请求，请查看本应用的通知使用权状态。";
            return repairResult;
        }
    }

    public static void repair(Context context) {
        if (!hasAccess(context)) {
            repairDeadline = 0;
            repairResult = "系统尚未授予本应用通知使用权。";
            return;
        }
        if (isConnected() || repairPending()) return;
        if (Build.VERSION.SDK_INT < 34) {
            repairResult = "请在系统设置中关闭再开启一次随笔账本的通知使用权。";
            return;
        }
        ComponentName component = new ComponentName(context, PaymentListener.class);
        lastReconnect = SystemClock.elapsedRealtime();
        repairDeadline = lastReconnect + WAIT_MS;
        systemStage = "";
        repairResult = "";
        try {
            // A rebind alone can be ignored when Android already considers the component enabled.
            NotificationListenerService.requestUnbind(component);
            NotificationListenerService.requestRebind(component);
        } catch (SecurityException rejected) {
            repairDeadline = 0;
            repairResult = "系统拒绝重置监听连接。请在授权设置中关闭再开启随笔账本的通知使用权。";
        }
    }

    public static boolean repairPending() {
        return repairDeadline != 0 && SystemClock.elapsedRealtime() < repairDeadline;
    }

    public static String repairMessage() {
        if (repairDeadline == 0) return repairResult;
        if (repairPending()) {
            return (systemStage.isEmpty() ? "已请求重新绑定" : systemStage) + "，正在等待系统确认连接。";
        }
        String stage = systemStage.isEmpty() ? "本次修复未观察到系统启动或绑定服务" : systemStage + "，尚未完成连接";
        return "15 秒内未收到连接确认。" + stage + "。可打开授权设置，将随笔账本的通知使用权关闭，再开启一次。";
    }

    static long beginProbe() {
        probeToken = Math.max(probeToken + 1, SystemClock.elapsedRealtimeNanos());
        probeReceived = false;
        probeDeadline = SystemClock.elapsedRealtime() + WAIT_MS;
        return probeToken;
    }

    static void probeObserved(long token) {
        if (token > 0 && token == probeToken) probeReceived = true;
    }

    static String probeMessage() {
        if (probeToken == 0) return "";
        if (probeReceived) return "监听服务已收到本次测试通知。微信和支付宝的付款通知可在上方分别查看。";
        if (SystemClock.elapsedRealtime() < probeDeadline) return "测试提醒已发出，正在等待监听服务接收。";
        return "15 秒内未观察到本次测试通知的回调。请查看上方的监听连接状态。";
    }

    static synchronized void record(Context context, String pkg, long time, String outcome, boolean receipt) {
        SharedPreferences prefs = context.getSharedPreferences("capture-health", Context.MODE_PRIVATE);
        SharedPreferences.Editor edit = prefs.edit();
        if (time >= prefs.getLong(pkg + ".time", 0)) {
            edit.putLong(pkg + ".time", time).putString(pkg + ".outcome", outcome);
        }
        if (receipt && time >= prefs.getLong(pkg + ".receiptTime", 0)) {
            edit.putLong(pkg + ".receiptTime", time).putString(pkg + ".receiptOutcome", outcome);
        }
        edit.apply();
    }

    public static String lastEvent(Context context, String pkg) {
        SharedPreferences prefs = context.getSharedPreferences("capture-health", Context.MODE_PRIVATE);
        long time = prefs.getLong(pkg + ".time", 0);
        if (time == 0) return "还没收到该应用的系统通知";
        SimpleDateFormat format = new SimpleDateFormat("M月d日 HH:mm:ss", Locale.CHINA);
        String recent = format.format(new Date(time)) + " · " + prefs.getString(pkg + ".outcome", "");
        long receipt = prefs.getLong(pkg + ".receiptTime", 0);
        String receiptOutcome = prefs.getString(pkg + ".receiptOutcome", "");
        if (receipt > 0 && (receipt != time || !receiptOutcome.equals(prefs.getString(pkg + ".outcome", "")))) {
            return recent + "\n最近交易凭证：" + format.format(new Date(receipt)) + " · " + receiptOutcome;
        }
        return recent;
    }
}
