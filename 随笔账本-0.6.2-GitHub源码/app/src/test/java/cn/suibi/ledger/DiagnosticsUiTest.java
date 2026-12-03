package cn.suibi.ledger;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

import java.time.YearMonth;
import java.time.Duration;
import java.util.ArrayList;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class DiagnosticsUiTest {
    @Test public void reminderTestUsesPaymentChannelAndReturnsToDiagnosticsWithoutBookingAnExpense() {
        Context app = RuntimeEnvironment.getApplication();
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        try (ActivityController<DiagnosticsActivity> window = Robolectric.buildActivity(DiagnosticsActivity.class).setup();
             Store store = new Store(app)) {
            assertTrue(findText(window.get(), "发送测试提醒").performClick());
            Notification alert = shadowOf(manager).getNotification("diagnostics:reminder", 0);
            assertNotNull(alert);
            assertEquals("payment_notes", alert.getChannelId());
            assertTrue(alert.extras.containsKey("testProbe"));
            assertEquals(R.drawable.ic_receipt, alert.getSmallIcon().getResId());
            Intent target = shadowOf(alert.contentIntent).getSavedIntent();
            assertEquals(DiagnosticsActivity.class.getName(), target.getComponent().getClassName());
            assertFalse(target.hasExtra("entryId"));
            assertFalse(CaptureStatus.probeMessage().contains("监听服务已收到"));
            ServiceController<PaymentListener> listener = Robolectric.buildService(PaymentListener.class).create();
            try {
                listener.get().onNotificationPosted(manager.getActiveNotifications()[0]);
                assertTrue(CaptureStatus.probeMessage(), CaptureStatus.probeMessage().contains("监听服务已收到"));
            } finally {
                listener.destroy();
            }
            YearMonth now = YearMonth.now();
            assertTrue(store.month(now.getYear(), now.getMonthValue()).isEmpty());
        }
    }

    @Test @Config(sdk = 35)
    public void openListenerSettingsTargetsThisService() {
        try (ActivityController<DiagnosticsActivity> window = Robolectric.buildActivity(DiagnosticsActivity.class).setup()) {
            DiagnosticsActivity activity = window.get();
            assertTrue(findText(activity, "打开授权设置").performClick());
            Intent settings = shadowOf(activity).getNextStartedActivity();
            assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, settings.getAction());
            assertEquals(new ComponentName(activity, PaymentListener.class).flattenToString(),
                    settings.getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME));
        }
    }

    @Test @Config(sdk = 35, shadows = ConnectionRepairTest.BindingRequests.class)
    public void authorizedRepairWaitsForSystemAndGuidesRecoveryAfterTimeout() {
        Context app = RuntimeEnvironment.getApplication();
        ComponentName component = new ComponentName(app, PaymentListener.class);
        shadowOf(app.getSystemService(NotificationManager.class)).setNotificationListenerAccessGranted(component, false);
        CaptureStatus.repair(app);
        shadowOf(app.getSystemService(NotificationManager.class)).setNotificationListenerAccessGranted(
                component, true);
        try (ActivityController<DiagnosticsActivity> window = Robolectric.buildActivity(DiagnosticsActivity.class).setup()) {
            DiagnosticsActivity activity = window.get();
            assertTrue(findText(activity, "修复监听连接").performClick());
            assertFalse(findText(activity, "等待连接").isEnabled());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(18));
            assertTrue(findText(activity, "修复监听连接").isEnabled());
            assertTrue(findText(activity, "15 秒内未收到连接确认").isShown());
        }
    }

    private TextView findText(DiagnosticsActivity activity, String text) {
        ArrayList<View> matches = new ArrayList<>();
        activity.findViewById(android.R.id.content).findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT);
        assertEquals(text, 1, matches.size());
        return (TextView) matches.get(0);
    }
}
