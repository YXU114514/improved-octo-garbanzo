package cn.suibi.ledger;

import android.app.NotificationManager;
import android.content.Context;
import android.database.DataSetObservable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;

/** One document transfer at a time, independent of the Activity and its configuration. */
final class BackupTransfer {
    static final DataSetObservable changes = new DataSetObservable();
    static boolean busy;
    static String message = "";

    static void start(Context context, Uri uri, boolean restore) {
        if (busy || uri == null) return;
        busy = true;
        message = restore ? "正在恢复账本…" : "正在导出备份…";
        changes.notifyChanged();
        Context app = context.getApplicationContext();
        new Thread(() -> {
            String result;
            boolean restored = false;
            try (Store store = new Store(app)) {
                if (restore) {
                    int count;
                    try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IOException("无法打开文件");
                        count = LedgerBackup.restore(store, in);
                        restored = true;
                    }
                    clearReplacedReminders(app, store);
                    result = "已恢复 " + count + " 笔账单，快捷备注和预算也已恢复。";
                } else {
                    int count = export(app, uri, store);
                    result = "已导出 " + count + " 笔账单，备份已保存到所选位置。";
                }
            } catch (IOException | RuntimeException e) {
                result = restored ? "账本已恢复。"
                        : restore ? "恢复失败，本机账本已保留。请选择完整且版本兼容的随笔账本备份文件。"
                        : "导出失败。请检查可用空间或换一个保存位置，然后重新导出。";
            }
            String outcome = result;
            boolean refreshLedger = restored;
            new Handler(Looper.getMainLooper()).post(() -> {
                busy = false;
                message = outcome;
                if (refreshLedger) Store.changes.notifyChanged();
                changes.notifyChanged();
            });
        }, "ledger-file-transfer").start();
    }

    private static int export(Context app, Uri uri, Store store) throws IOException {
        // Finish the database snapshot locally before opening a possibly slow external provider.
        File staged = File.createTempFile("ledger-export-", ".tmp", app.getCacheDir());
        try {
            int count;
            try (OutputStream local = new FileOutputStream(staged)) {
                count = LedgerBackup.write(store, local);
            }
            try (OutputStream destination = app.getContentResolver().openOutputStream(uri, "wt")) {
                if (destination == null) throw new IOException("无法写入文件");
                Files.copy(staged.toPath(), destination);
            }
            return count;
        } finally {
            staged.delete();
        }
    }

    private static void clearReplacedReminders(Context app, Store store) {
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        for (StatusBarNotification reminder : manager.getActiveNotifications()) {
            String tag = reminder.getTag();
            if (tag != null && tag.startsWith("entry:")) {
                long oldId = Long.parseLong(tag.substring("entry:".length()));
                if (store.get(oldId) == null) manager.cancel(tag, reminder.getId());
            }
        }
    }

    private BackupTransfer() {}
}
