package cn.suibi.ledger;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Looper;
import android.service.notification.NotificationListenerService;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowNotificationListenerService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = ConnectionRepairTest.BindingRequests.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class ConnectionRepairTest {
    @Implements(NotificationListenerService.class)
    public static class BindingRequests extends ShadowNotificationListenerService {
        static final List<String> actions = new ArrayList<>();
        static final List<ComponentName> components = new ArrayList<>();

        @Implementation(minSdk = 34)
        protected static void requestUnbind(ComponentName component) {
            actions.add("unbind");
            components.add(component);
        }

        @Implementation(minSdk = 24)
        protected static void requestRebind(ComponentName component) {
            actions.add("bind");
            components.add(component);
        }
    }

    private Context app;
    private ComponentName component;
    private NotificationManager notifications;
    private ServiceController<PaymentListener> service;

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        component = new ComponentName(app, PaymentListener.class);
        notifications = app.getSystemService(NotificationManager.class);
        setAccess(false);
        CaptureStatus.repair(app);
        BindingRequests.actions.clear();
        BindingRequests.components.clear();
    }

    @After public void tearDown() {
        setAccess(false);
        if (service != null) service.destroy();
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.MINUTES);
    }

    @Test public void grantedButDisconnectedResetsOnceAndWaitsForTheConnectionCallback() {
        setAccess(true);
        CaptureStatus.repair(app);
        CaptureStatus.repair(app);
        assertEquals(Arrays.asList("unbind", "bind"), BindingRequests.actions);
        assertEquals(Arrays.asList(component, component), BindingRequests.components);
        assertTrue(CaptureStatus.repairPending());
        assertFalse(CaptureStatus.isConnected());

        service = Robolectric.buildService(PaymentListener.class).create();
        assertFalse(CaptureStatus.isConnected());
        service.get().onListenerConnected();
        assertTrue(CaptureStatus.isConnected());
        assertFalse(CaptureStatus.repairPending());
        assertTrue(CaptureStatus.repairMessage().contains("已连接"));
        setAccess(false);
        service.get().onListenerDisconnected();
        assertFalse(CaptureStatus.isConnected());
    }

    @Test public void noUserGrantDoesNotRequestABindOrUnbind() {
        CaptureStatus.repair(app);
        shadowOf(Looper.getMainLooper()).idleFor(30, TimeUnit.SECONDS);
        assertTrue(BindingRequests.actions.isEmpty());
        assertFalse(CaptureStatus.repairPending());
        assertFalse(CaptureStatus.isConnected());
    }

    @Test public void repairTimesOutIfTheSystemNeverCallsBack() {
        setAccess(true);
        CaptureStatus.repair(app);
        shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.SECONDS);
        assertFalse(CaptureStatus.repairPending());
        assertFalse(CaptureStatus.isConnected());
        assertFalse(CaptureStatus.repairMessage().isEmpty());
        CaptureStatus.repair(app);
        assertEquals(Arrays.asList("unbind", "bind", "unbind", "bind"), BindingRequests.actions);
    }

    @Test public void staleOrUnrelatedNotificationCannotCompleteTheCurrentProbe() {
        long first = CaptureStatus.beginProbe();
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS);
        long current = CaptureStatus.beginProbe();
        assertNotEquals(first, current);
        String waiting = CaptureStatus.probeMessage();
        CaptureStatus.probeObserved(first);
        assertEquals(waiting, CaptureStatus.probeMessage());
        CaptureStatus.probeObserved(current + 17);
        assertEquals(waiting, CaptureStatus.probeMessage());
        CaptureStatus.probeObserved(current);
        assertTrue(CaptureStatus.probeMessage().contains("监听服务已收到"));
    }

    private void setAccess(boolean allowed) {
        shadowOf(notifications).setNotificationListenerAccessGranted(component, allowed);
    }
}
