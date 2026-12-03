package cn.suibi.ledger;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class MonthlyReports extends JobService {
    private static final String CHANNEL = "monthly_reports";
    private static final int JOB_ID = 9201;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private JobParameters running;

    public static void schedule(Context context) {
        Context app = context.getApplicationContext();
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(JOB_ID) == null) {
            JobInfo check = new JobInfo.Builder(JOB_ID, new ComponentName(app, MonthlyReports.class))
                    .setPersisted(true)
                    .setPeriodic(TimeUnit.HOURS.toMillis(12))
                    .build();
            scheduler.schedule(check);
        }
        WORKER.execute(() -> notifyPreviousMonth(app, LocalDate.now()));
    }

    @Override public boolean onStartJob(JobParameters params) {
        running = params;
        WORKER.execute(() -> {
            try {
                notifyPreviousMonth(getApplicationContext(), LocalDate.now());
            } finally {
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (running == params) {
                        running = null;
                        jobFinished(params, false);
                    }
                });
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        running = null;
        return true;
    }

    static void notifyPreviousMonth(Context context, LocalDate today) {
        YearMonth month = YearMonth.from(today).minusMonths(1);
        String key = month.toString();
        SharedPreferences sent = context.getSharedPreferences("reports", MODE_PRIVATE);
        if (key.equals(sent.getString("lastReported", ""))) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if ((Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) || !manager.areNotificationsEnabled()) return;

        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "每月账单", NotificationManager.IMPORTANCE_DEFAULT));
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) return;
        List<Store.Entry> entries;
        try (Store store = new Store(context)) {
            entries = store.month(month.getYear(), month.getMonthValue());
        }
        if (entries.isEmpty()) return;

        MonthTotals totals = MonthTotals.of(entries);
        String summary = "共 " + entries.size() + " 笔，净支出 ¥" + totals.net.toPlainString();
        String amounts = "支出 ¥" + totals.spent.toPlainString() + "，退款 ¥" + totals.refunded.toPlainString();
        if (totals.income.signum() > 0) {
            summary = "共 " + entries.size() + " 笔，结余 ¥" + totals.balance.toPlainString();
            amounts += "，收入 ¥" + totals.income.toPlainString();
        }
        Intent intent = new Intent(context, MainActivity.class)
                .setAction("cn.suibi.ledger.REPORT." + key)
                .putExtra("reportYear", month.getYear()).putExtra("reportMonth", month.getMonthValue())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent view = PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_receipt)
                .setContentTitle(month.getYear() + " 年 " + month.getMonthValue()
                        + (totals.income.signum() > 0 ? " 月收支报告" : " 月支出报告"))
                .setContentText(summary)
                .setStyle(new Notification.BigTextStyle().bigText(summary + "\n" + amounts))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(view).setAutoCancel(true).build();
        manager.notify("month-" + key, 1, notification);
        sent.edit().putString("lastReported", key).apply();
    }
}
