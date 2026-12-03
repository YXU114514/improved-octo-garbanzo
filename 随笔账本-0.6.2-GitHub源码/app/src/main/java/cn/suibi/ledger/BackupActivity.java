package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.DataSetObserver;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static cn.suibi.ledger.LedgerViews.*;

public final class BackupActivity extends Activity {
    private static final int EXPORT = 1, RESTORE = 2;
    private final DataSetObserver observer = new DataSetObserver() {
        @Override public void onChanged() { refresh(); }
    };
    private LedgerViews ui;
    private TextView export, restore, status;
    private Uri awaitingConfirmation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new LedgerViews(this);
        FrameLayout root = ui.window(this);
        LinearLayout page = ui.stack();
        int width = getResources().getConfiguration().screenWidthDp > 640 ? ui.dp(640) : MATCH;
        root.addView(page, new FrameLayout.LayoutParams(width, MATCH, Gravity.CENTER_HORIZONTAL));
        LinearLayout bar = ui.row();
        ui.pad(bar, 8, 6);
        bar.addView(ui.button("‹  返回", PAPER, FOREST, this::finish));
        page.addView(bar);
        ScrollView scroll = new ScrollView(this);
        page.addView(scroll, MATCH, MATCH);
        LinearLayout body = ui.stack();
        ui.pad(body, 16, 12);
        scroll.addView(body);
        body.addView(ui.label("备份与恢复", 26, INK, true));
        ui.gap(body, 16);
        LinearLayout card = ui.card(CARD);
        body.addView(card);
        card.addView(ui.label("换机备份", 19, INK, true));
        ui.gap(card, 8);
        card.addView(ui.label("在旧手机导出文件，传到新手机后在这里恢复。备份包含账单、快捷备注和预算，文件未加密。", 15, MUTED, false));
        ui.gap(card, 16);
        export = ui.button("导出备份", FOREST, CARD, () -> pick(EXPORT));
        restore = ui.button("从文件恢复", PALE, FOREST, () -> pick(RESTORE));
        card.addView(export);
        ui.gap(card, 8);
        card.addView(restore);
        ui.gap(body, 12);
        status = ui.label("", 15, INK, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        if (state != null) {
            awaitingConfirmation = state.getParcelable("restoreUri");
            if (awaitingConfirmation != null && !BackupTransfer.busy) confirmRestore();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        BackupTransfer.changes.registerObserver(observer);
        refresh();
    }

    @Override protected void onStop() {
        BackupTransfer.changes.unregisterObserver(observer);
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putParcelable("restoreUri", awaitingConfirmation);
    }

    private void refresh() {
        export.setEnabled(!BackupTransfer.busy);
        restore.setEnabled(!BackupTransfer.busy);
        export.setAlpha(BackupTransfer.busy ? .55f : 1f);
        restore.setAlpha(BackupTransfer.busy ? .55f : 1f);
        status.setText(BackupTransfer.message);
    }

    private void pick(int request) {
        boolean writing = request == EXPORT;
        Intent intent = new Intent(writing ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(writing ? "application/octet-stream" : "*/*");
        if (writing) {
            String date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT));
            intent.putExtra(Intent.EXTRA_TITLE, "随笔账本-" + date + ".suibi");
        }
        try {
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException ex) {
            status.setText("未找到系统文件选择器，请启用系统的「文件」应用后重试。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) {
            status.setText("无法访问这个文件，请用系统文件选择器重新选择。");
            return;
        }
        if (request == EXPORT) {
            BackupTransfer.start(this, uri, false);
        } else if (request == RESTORE) {
            awaitingConfirmation = uri;
            confirmRestore();
        }
    }

    private void confirmRestore() {
        new AlertDialog.Builder(this).setTitle("用备份替换本机账本？")
                .setMessage("恢复后，本机的账单、快捷备注和预算将全部以所选文件为准。若要保留现有记录，请先取消并导出备份。")
                .setNegativeButton("取消", (dialog, which) -> awaitingConfirmation = null)
                .setOnCancelListener(dialog -> awaitingConfirmation = null)
                .setPositiveButton("替换并恢复", (dialog, which) -> {
                    Uri uri = awaitingConfirmation;
                    awaitingConfirmation = null;
                    BackupTransfer.start(this, uri, true);
                }).show();
    }
}
