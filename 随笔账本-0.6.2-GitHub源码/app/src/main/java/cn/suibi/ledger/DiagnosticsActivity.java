package cn.suibi.ledger;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import static cn.suibi.ledger.LedgerViews.*;

public final class DiagnosticsActivity extends Activity {
    private static final String CHANNEL = "payment_notes";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshStatus();
            main.postDelayed(this, 2000);
        }
    };

    private LedgerViews ui;
    private NotificationManager notifications;
    private TextView access, connection, wechat, alipay, reminder, testResult, reconnect, connectionResult;
    private String localConnectionMessage = "";
    private boolean testFailed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        notifications = getSystemService(NotificationManager.class);
        ui = new LedgerViews(this);
        PaymentListener.ensureChannel(this);
        buildPage();
        if (state != null) {
            testResult.setText(state.getString("testResult", ""));
            localConnectionMessage = state.getString("localConnectionMessage", "");
            testFailed = state.getBoolean("testFailed");
        }
        if (testResult.length() > 0) testResult.setVisibility(View.VISIBLE);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh.run();
    }

    @Override protected void onPause() {
        main.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("testResult", testResult.getText().toString());
        state.putString("localConnectionMessage", localConnectionMessage);
        state.putBoolean("testFailed", testFailed);
        super.onSaveInstanceState(state);
    }

    private void buildPage() {
        FrameLayout root = ui.window(this);
        LinearLayout page = ui.stack();
        int pageWidth = getResources().getConfiguration().screenWidthDp > 640 ? ui.dp(640) : MATCH;
        root.addView(page, new FrameLayout.LayoutParams(pageWidth, MATCH, Gravity.CENTER_HORIZONTAL));
        LinearLayout bar = ui.row();
        ui.pad(bar, 8, 6);
        bar.addView(ui.button("‹  返回", PAPER, FOREST, this::finish));
        page.addView(bar);
        ScrollView scroll = new ScrollView(this);
        page.addView(scroll, MATCH, MATCH);
        LinearLayout sections = ui.stack();
        ui.pad(sections, 16, 10);
        scroll.addView(sections);
        sections.addView(ui.label("记账诊断", 26, INK, true));
        ui.gap(sections, 16);

        LinearLayout listener = section(sections, "通知监听");
        access = statusRow(listener, "系统通知使用权");
        connection = statusRow(listener, "监听服务连接");
        ui.gap(listener, 12);
        LinearLayout actions = ui.row();
        actions.addView(ui.button("打开授权设置", PALE, FOREST, this::openListenerSettings), ui.weight());
        ui.gap(actions, 8);
        reconnect = ui.button("重新连接", CARD, FOREST, this::requestReconnect);
        actions.addView(reconnect, ui.weight());
        listener.addView(actions);
        connectionResult = feedback(listener);

        LinearLayout events = section(sections, "最近收到的系统通知");
        events.addView(ui.label("仅保存最近通知的时间和处理结果。", 14, MUTED, false));
        wechat = eventRow(events, "微信");
        alipay = eventRow(events, "支付宝");
        ui.gap(events, 12);
        events.addView(ui.label("付款后如果时间没有变化，请查看手机通知栏里是否出现了该应用的付款通知。",
                14, MUTED, false));

        LinearLayout test = section(sections, "付款提醒测试");
        reminder = statusRow(test, "本应用提醒");
        ui.gap(test, 8);
        test.addView(ui.label("发送一条不入账的测试通知，检查系统能否把它回传到账本。"
                + "微信和支付宝是否发出付款通知，请看上方时间。若前台没有横幅，可下拉通知栏查看。",
                14, MUTED, false));
        ui.gap(test, 12);
        test.addView(ui.button("发送测试提醒", FOREST, CARD, this::sendTest));
        testResult = feedback(test);
        test.addView(ui.button("打开提醒设置", CARD, FOREST, this::openReminderSettings));
    }

    private LinearLayout section(LinearLayout parent, String title) {
        LinearLayout card = ui.card(CARD);
        card.addView(ui.label(title, 19, INK, true));
        ui.gap(card, 6);
        parent.addView(card);
        ui.gap(parent, 12);
        return card;
    }

    private TextView statusRow(LinearLayout parent, String label) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 5);
        row.addView(ui.label(label, 15, MUTED, false), ui.weight());
        TextView value = ui.label("", 15, INK, true);
        row.addView(value);
        parent.addView(row);
        return value;
    }

    private TextView eventRow(LinearLayout parent, String label) {
        ui.gap(parent, 12);
        parent.addView(ui.label(label, 15, INK, true));
        TextView detail = ui.label("", 14, MUTED, false);
        parent.addView(detail);
        return detail;
    }

    private TextView feedback(LinearLayout parent) {
        TextView text = ui.label("", 14, MUTED, false);
        ui.pad(text, 0, 8);
        text.setVisibility(View.GONE);
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        parent.addView(text);
        return text;
    }

    private static void showFeedback(TextView target, String text) {
        if (!text.contentEquals(target.getText())) target.setText(text);
        target.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void refreshStatus() {
        boolean granted = CaptureStatus.hasAccess(this);
        boolean connected = CaptureStatus.isConnected();
        setState(access, granted ? "已授权" : "未授权", granted);
        setState(connection, connected ? "已连接" : "未连接", connected);
        boolean pending = CaptureStatus.repairPending();
        reconnect.setText(connected ? "复查通知栏" : pending ? "等待连接" :
                Build.VERSION.SDK_INT >= 34 ? "修复监听连接" : "重置通知授权");
        reconnect.setEnabled(granted && !pending);
        reconnect.setAlpha(reconnect.isEnabled() ? 1f : 0.48f);
        showFeedback(connectionResult, localConnectionMessage.isEmpty() ?
                CaptureStatus.repairMessage() : localConnectionMessage);
        wechat.setText(CaptureStatus.lastEvent(this, PaymentParser.WECHAT));
        alipay.setText(CaptureStatus.lastEvent(this, PaymentParser.ALIPAY));
        int importance = importance();
        if (!appCanNotify()) setState(reminder, "应用通知已关闭", false);
        else if (importance == NotificationManager.IMPORTANCE_NONE) setState(reminder, "付款频道已关闭", false);
        else if (importance < NotificationManager.IMPORTANCE_HIGH) setState(reminder, "频道未设为高优先级", false);
        else setState(reminder, "付款频道已开启", true);
        String probe = CaptureStatus.probeMessage();
        if (!testFailed && !probe.isEmpty()) showFeedback(testResult, probe);
    }

    private void setState(TextView view, String text, boolean enabled) {
        view.setText(text);
        view.setTextColor(enabled ? FOREST : WARM);
    }

    private boolean appCanNotify() {
        return notifications.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
    }

    private int importance() {
        NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
        return channel == null ? NotificationManager.IMPORTANCE_NONE : channel.getImportance();
    }

    private void requestReconnect() {
        if (CaptureStatus.isConnected()) {
            localConnectionMessage = CaptureStatus.reconnect(this);
        } else if (Build.VERSION.SDK_INT >= 34) {
            localConnectionMessage = "";
            CaptureStatus.repair(this);
        } else {
            localConnectionMessage = "在系统设置中，只将随笔账本的通知使用权关闭，再开启一次。返回后查看连接状态。";
            openListenerSettings();
        }
        refreshStatus();
    }

    private void openListenerSettings() {
        if (Build.VERSION.SDK_INT >= 30) {
            Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            new ComponentName(this, PaymentListener.class).flattenToString());
            if (launchSettings(detail)) return;
        }
        if (!launchSettings(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) {
            localConnectionMessage = "请在手机的系统设置中搜索“通知使用权”，打开随笔账本。";
            showFeedback(connectionResult, localConnectionMessage);
        }
    }

    private void openReminderSettings() {
        Intent settings;
        if (appCanNotify()) {
            settings = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL);
        } else {
            settings = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        }
        if (!launchSettings(settings.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()))) {
            testFailed = true;
            showFeedback(testResult, "请在手机的系统设置中搜索“应用通知”，打开随笔账本的提醒设置。");
        }
    }

    private boolean launchSettings(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private void sendTest() {
        int level = importance();
        if (!appCanNotify() || level == NotificationManager.IMPORTANCE_NONE) {
            testFailed = true;
            showFeedback(testResult, "提醒已关闭。请点“打开提醒设置”启用应用通知或付款频道，再发送测试。");
            return;
        }
        Intent open = new Intent(this, DiagnosticsActivity.class)
                .setData(Uri.parse("suibi://diagnostics/reminder-test"))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent target = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Bundle extras = new Bundle();
        extras.putLong("testProbe", CaptureStatus.beginProbe());
        Notification test = new Notification.Builder(this, CHANNEL)
                .setExtras(extras)
                .setSmallIcon(R.drawable.ic_receipt)
                .setContentTitle("随笔账本 · 测试提醒")
                .setContentText("付款提醒频道测试，点此返回记账诊断。")
                .setContentIntent(target)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build();
        try {
            notifications.notify("diagnostics:reminder", 0, test);
            testFailed = false;
            showFeedback(testResult, "测试提醒已发送。若只在通知栏中看到，请检查该频道的横幅选项和手机勿扰模式。");
        } catch (SecurityException denied) {
            testFailed = true;
            showFeedback(testResult, "系统拒绝发送。请打开本应用的提醒设置后重试。");
        }
        refreshStatus();
    }
}
