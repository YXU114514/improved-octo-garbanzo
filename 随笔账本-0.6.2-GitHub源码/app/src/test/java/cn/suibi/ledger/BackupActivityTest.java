package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity.IntentForResult;
import org.robolectric.shadows.ShadowAlertDialog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BackupActivityTest {
    @Test public void openFromSettingsSelectDocumentAndConfirmBeforeReplacingLedger() throws Exception {
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            find(home.get().getWindow().getDecorView(), "记账设置").performClick();
            find(ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView(), "备份与恢复").performClick();
            assertEquals(BackupActivity.class.getName(),
                    shadowOf(home.get()).getNextStartedActivity().getComponent().getClassName());
        }
        try (ActivityController<BackupActivity> controller = Robolectric.buildActivity(BackupActivity.class).setup();
             Store store = new Store(controller.get())) {
            BackupActivity ui = controller.get();
            long recorded = store.addManual(2500, "餐饮", "面条", System.currentTimeMillis());
            Uri file = Uri.parse("content://documents/ledger.suibi");
            ByteArrayOutputStream document = new ByteArrayOutputStream();
            shadowOf(ui.getContentResolver()).registerOutputStream(file, document);
            find(ui.getWindow().getDecorView(), "导出备份").performClick();
            IntentForResult create = shadowOf(ui).getNextStartedActivityForResult();
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, create.intent.getAction());
            assertTrue(create.intent.hasCategory(Intent.CATEGORY_OPENABLE));
            assertTrue(create.intent.getStringExtra(Intent.EXTRA_TITLE).endsWith(".suibi"));
            Intent result = new Intent().setData(file);
            ui.onActivityResult(create.requestCode, Activity.RESULT_OK, result);
            waitForTransfer();
            assertTrue(BackupTransfer.message, BackupTransfer.message.startsWith("已导出 1 笔"));

            store.delete(recorded);
            long local = store.addManual(123, "", "仅本机", System.currentTimeMillis());
            NotificationManager manager = ui.getSystemService(NotificationManager.class);
            PaymentListener.ensureChannel(ui);
            manager.notify("entry:" + local, 0, new Notification.Builder(ui, PaymentListener.CHANNEL)
                    .setSmallIcon(R.drawable.ic_receipt).setContentTitle("旧账单").build());
            shadowOf(ui.getContentResolver()).registerInputStreamSupplier(file,
                    () -> new ByteArrayInputStream(document.toByteArray()));
            find(ui.getWindow().getDecorView(), "从文件恢复").performClick();
            IntentForResult open = shadowOf(ui).getNextStartedActivityForResult();
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, open.intent.getAction());
            ui.onActivityResult(open.requestCode, Activity.RESULT_OK, result);
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("仅本机", store.get(local).note);
            assertFalse(BackupTransfer.busy);
            assertNotNull(shadowOf(manager).getNotification("entry:" + local, 0));

            ui.onActivityResult(open.requestCode, Activity.RESULT_OK, result);
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            waitForTransfer();
            assertTrue(BackupTransfer.message, BackupTransfer.message.startsWith("已恢复 1 笔"));
            assertNull(store.get(local));
            assertNull(shadowOf(manager).getNotification("entry:" + local, 0));
            YearMonth month = YearMonth.now();
            assertEquals("面条", store.month(month.getYear(), month.getMonthValue()).get(0).note);

            shadowOf(ui.getContentResolver()).registerInputStream(file, new ByteArrayInputStream(new byte[]{1,2,3}));
            ui.onActivityResult(open.requestCode, Activity.RESULT_OK, result);
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            waitForTransfer();
            assertTrue(BackupTransfer.message, BackupTransfer.message.contains("恢复失败"));
            assertEquals("面条", store.month(month.getYear(), month.getMonthValue()).get(0).note);
        }
    }

    private static void waitForTransfer() throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        shadowOf(Looper.getMainLooper()).idle();
        while (BackupTransfer.busy && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertFalse("Transfer did not finish", BackupTransfer.busy);
    }

    private static TextView find(View root, String label) {
        ArrayList<View> matches = new ArrayList<>();
        root.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        for (View v : matches) {
            if (v instanceof TextView && label.contentEquals(((TextView) v).getText())) return (TextView) v;
        }
        throw new AssertionError("Missing control " + label);
    }
}
