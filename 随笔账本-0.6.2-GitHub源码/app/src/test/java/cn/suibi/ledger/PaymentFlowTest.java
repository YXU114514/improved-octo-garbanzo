package cn.suibi.ledger;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PaymentFlowTest {
    private Application app;
    private Store store;
    private NotificationManager manager;
    private ServiceController<PaymentListener> listener;

    @Before public void start() {
        app = RuntimeEnvironment.getApplication();
        store = new Store(app);
        manager = app.getSystemService(NotificationManager.class);
        listener = Robolectric.buildService(PaymentListener.class).create();
    }

    @After public void close() {
        listener.destroy();
        store.close();
    }

    @Test public void paymentAlertsLeadToSeparatePendingEntriesAndSkipUnrelatedMessages() throws Exception {
        long first = System.currentTimeMillis() - 60000;
        post("com.tencent.mm", "同事", "明天午饭付款成功 99 元", 5, first);
        post("com.eg.android.AlipayGphone", "支付宝", "退款处理中，预计到账 39.00元", 6, first);
        post("com.tencent.mm", "微信支付", "付款成功28.50元", 7, first);
        post("com.tencent.mm", "微信支付", "付款成功28.50元", 7, first);
        post("com.eg.android.AlipayGphone", "支付宝", "支付成功，实付 18.90 元", 8, first + 3000);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (manager.getActiveNotifications().length < 2 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        YearMonth month = YearMonth.from(java.time.Instant.ofEpochMilli(first).atZone(ZoneId.systemDefault()));
        List<Store.Entry> entries = store.month(month.getYear(), month.getMonthValue());
        assertEquals(2, entries.size());
        assertEquals(1890L, entries.get(0).cents);
        assertEquals(2850L, entries.get(1).cents);
        for (Store.Entry entry : entries) {
            assertEquals("", entry.note);
            Notification reminder = shadowOf(manager).getNotification("entry:" + entry.id, 0);
            assertNotNull(reminder);
            Intent target = shadowOf(reminder.contentIntent).getSavedIntent();
            assertEquals(MainActivity.class.getName(), target.getComponent().getClassName());
            assertEquals(entry.id, target.getLongExtra("entryId", -1));
        }
    }

    @Test public void previousMonthReportIncludesPendingAndRollsOverNewYear() {
        long dec = millis(2026, 12, 31);
        long jan = millis(2027, 1, 1);
        store.capture("微信支付", "one", 2850, dec);
        store.addManual(999, "买菜", "青菜", dec);
        store.addManual(1200, "交通", "公交", jan);
        MonthlyReports.notifyPreviousMonth(app, LocalDate.of(2027, 1, 2));
        Notification report = shadowOf(manager).getNotification("month-2026-12", 1);
        assertEquals("共 2 笔，净支出 ¥38.49", report.extras.getString(Notification.EXTRA_TEXT));
        Intent target = shadowOf(report.contentIntent).getSavedIntent();
        assertEquals(2026, target.getIntExtra("reportYear", 0));
        assertEquals(12, target.getIntExtra("reportMonth", 0));
        manager.cancel("month-2026-12", 1);
        MonthlyReports.notifyPreviousMonth(app, LocalDate.of(2027, 1, 3));
        assertNull(shadowOf(manager).getNotification("month-2026-12", 1));
    }

    @Test public void alipaySingleDebitSummaryAndItsChildBookOnePendingExpenseInEitherOrder() throws Exception {
        long now = millis(2026, 12, 3);
        StatusBarNotification summary = alipayDebit(31, now, true, now);
        StatusBarNotification child = alipayDebit(32, now, false, now + 200);
        listener.get().onNotificationPosted(summary);
        awaitOutcome("已入账");
        Store.Entry first = store.month(2026, 12).get(0);
        assertEquals("支付宝", first.source);
        assertEquals(95, first.cents);
        assertTrue(first.note.isEmpty());
        Notification alert = shadowOf(manager).getNotification("entry:" + first.id, 0);
        assertNotNull(alert);
        assertEquals(first.id, shadowOf(alert.contentIntent).getSavedIntent().getLongExtra("entryId", -1));

        listener.destroy();
        listener = Robolectric.buildService(PaymentListener.class).create();
        listener.get().onNotificationPosted(child);
        awaitOutcome("已处理过");
        assertEquals(1, store.month(2026, 12).size());

        // A second payment of exactly the same amount at the same shop.
        StatusBarNotification nextChild = alipayDebit(33, now + 10000, false, now + 10000);
        StatusBarNotification nextSummary = alipayDebit(31, now + 10000, true, now + 10200);
        listener.get().onNotificationPosted(nextChild);
        awaitOutcome("已入账");
        listener.get().onNotificationPosted(nextSummary);
        awaitOutcome("已处理过");
        assertEquals(2, store.month(2026, 12).size());
        assertEquals(2, manager.getActiveNotifications().length);

        store.delete(first.id);
        String scan = listener.get().inspectRecent(new StatusBarNotification[]{summary, child, nextChild, nextSummary}, now + 20000);
        assertTrue(scan, scan.contains("支付宝 4 条"));
        // Queue a later receipt so its outcome acts as a barrier for all rescan writes.
        post(PaymentParser.ALIPAY, "支付宝", "付款成功 3.00元", 50, now + 30000);
        awaitOutcome("已入账");
        List<Store.Entry> remaining = store.month(2026, 12);
        assertEquals(2, remaining.size());
        assertEquals(300, remaining.get(0).cents);
        assertEquals(95, remaining.get(1).cents);
        assertNull(store.get(first.id));
    }

    @Test public void alipayChildrenWithDifferentKeysRemainSeparateEvenWithIdenticalTextAndTime() throws Exception {
        long now = millis(2026, 12, 3);
        listener.get().onNotificationPosted(alipayDebit(201, now, false, now));
        listener.get().onNotificationPosted(alipayDebit(202, now, false, now + 100));
        listener.get().onNotificationPosted(alipayDebit(203, now, true, now + 200));
        awaitOutcome("已处理过");
        assertEquals(2, store.month(2026, 12).size());
        assertEquals(2, manager.getActiveNotifications().length);
    }

    @Test @Config(sdk = 35)
    public void alipayPointsNoticeInScreenshotBooksSixYuanEightyOnRescan() throws Exception {
        long now = System.currentTimeMillis();
        long when = now - 600_000;
        String screenshot = "你有一笔6.80元的支出，点击领取2个支付宝积分。使用花呗支付，确认收货的订单…";
        Notification notice = new Notification.Builder(app, "alipay-payments")
                .setSmallIcon(R.drawable.ic_receipt).setGroup("trade").setGroupSummary(true)
                .setContentTitle("交易提醒").setContentText(screenshot).setWhen(when).build();
        String scan = listener.get().inspectRecent(
                new StatusBarNotification[]{event(PaymentParser.ALIPAY, 41, notice, when)}, now);
        assertTrue(scan, scan.contains("支付宝 1 条"));
        awaitOutcome("已从通知栏补记");
        YearMonth month = YearMonth.from(java.time.Instant.ofEpochMilli(when).atZone(ZoneId.systemDefault()));
        List<Store.Entry> entries = store.month(month.getYear(), month.getMonthValue());
        assertEquals(1, entries.size());
        assertEquals("支付宝", entries.get(0).source);
        assertFalse(entries.get(0).refund);
        assertEquals(680L, entries.get(0).cents);
        assertEquals(0, manager.getActiveNotifications().length);
    }

    @Test public void alipayPendingGroupMatchSurvivesBackupAndRestore() throws Exception {
        long now = millis(2026, 12, 3);
        listener.get().onNotificationPosted(alipayDebit(301, now, true, now));
        awaitOutcome("已入账");
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        assertEquals(1, LedgerBackup.write(store, backup));
        assertEquals(1, LedgerBackup.restore(store, new ByteArrayInputStream(backup.toByteArray())));
        listener.get().onNotificationPosted(alipayDebit(302, now, false, now + 200));
        awaitOutcome("已处理过");
        assertEquals(1, store.month(2026, 12).size());
    }

    private StatusBarNotification alipayDebit(int id, long when, boolean summary, long postedAt) {
        Notification notice = new Notification.Builder(app, "alipay-payments")
                .setSmallIcon(R.drawable.ic_receipt).setGroup("trade").setGroupSummary(summary)
                .setContentTitle("交易提醒").setContentText("你有一笔0.95元的支出 ，xxxxx")
                .setWhen(when).build();
        return event(PaymentParser.ALIPAY, id, notice, postedAt);
    }

    private void awaitOutcome(String expected) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        String outcome = CaptureStatus.lastEvent(app, PaymentParser.ALIPAY);
        while (!outcome.contains(expected) && System.nanoTime() < deadline) {
            Thread.sleep(20);
            outcome = CaptureStatus.lastEvent(app, PaymentParser.ALIPAY);
        }
        assertTrue(outcome, outcome.contains(expected));
    }

    @Test public void deletedFalsePositiveIsNotReinsertedOnReplay() {
        long now = System.currentTimeMillis();
        long id = store.capture("支付宝", "sample", 3100, now);
        store.delete(id);
        assertEquals(-1L, store.capture("支付宝", "sample", 3100, now));
        assertNull(store.get(id));
    }

    @Test public void completedRefundsUpdateTheReceiptMonthOnceAndOpenTheRefundEntry() throws Exception {
        long purchaseTime = millis(2026, 12, 31);
        long postedAt = millis(2027, 1, 2);
        String order = "原订单号：O123456789";
        String wechatRefund = "退款到账通知\n原支付金额：100.00元\n本次退款金额：20.00元\n退款已到账\n" + order;
        post(PaymentParser.WECHAT, "微信支付", "支付成功100.00元，订单号：O123456789", 1, purchaseTime);
        post(PaymentParser.WECHAT, "微信支付", wechatRefund + "\n退款单号：R123456780", 2, postedAt);
        post(PaymentParser.WECHAT, "微信支付", wechatRefund + "\n退款单号：R123456780", 3, postedAt + 1);
        post(PaymentParser.WECHAT, "微信支付", wechatRefund + "\n退款单号：R123456781", 4, postedAt + 2);
        post(PaymentParser.ALIPAY, "支付宝", "退款申请已提交，退款金额3.20元", 5, postedAt + 3);
        post(PaymentParser.ALIPAY, "支付宝", "退款成功，退款金额：￥3.20", 6, postedAt + 4);

        long deadline = System.nanoTime() + 5_000_000_000L;
        while (manager.getActiveNotifications().length < 4 && System.nanoTime() < deadline) Thread.sleep(20);
        assertEquals(4, manager.getActiveNotifications().length);
        List<Store.Entry> december = store.month(2026, 12);
        List<Store.Entry> january = store.month(2027, 1);
        assertEquals(1, december.size());
        assertFalse(december.get(0).refund);
        assertEquals("100.00", MonthTotals.of(december).net.toPlainString());
        assertEquals(3, january.size());
        MonthTotals totals = MonthTotals.of(january);
        assertEquals("0.00", totals.spent.toPlainString());
        assertEquals("43.20", totals.refunded.toPlainString());
        assertEquals("-43.20", totals.net.toPlainString());
        for (Store.Entry entry : january) {
            assertTrue(entry.refund);
            Notification reminder = shadowOf(manager).getNotification("entry:" + entry.id, 0);
            assertTrue(reminder.extras.getString(Notification.EXTRA_TITLE).contains("退款到账"));
            assertEquals(entry.id, shadowOf(reminder.contentIntent).getSavedIntent().getLongExtra("entryId", -1));
        }
        MonthlyReports.notifyPreviousMonth(app, LocalDate.of(2027, 2, 1));
        Notification monthly = shadowOf(manager).getNotification("month-2027-01", 1);
        assertEquals("共 3 笔，净支出 ¥-43.20", monthly.extras.getString(Notification.EXTRA_TEXT));
        assertTrue(monthly.extras.getString(Notification.EXTRA_BIG_TEXT).contains("支出 ¥0.00，退款 ¥43.20"));
    }

    @Test public void reconnectRecoversRecentVisibleReceiptsWithoutDuplicateBookingsOrStaleAlerts() throws Exception {
        long now = System.currentTimeMillis();
        long when = now - 600_000L;
        Notification receipt = new Notification.Builder(app, "sample")
                .setSmallIcon(R.drawable.ic_receipt).setContentTitle("微信支付")
                .setStyle(new Notification.InboxStyle()
                        .addLine("微信支付凭证").addLine("支付金额：￥28.50"))
                .setWhen(when).build();
        StatusBarNotification current = event(PaymentParser.WECHAT, 101, receipt, when);
        long twoDaysAgo = now - 172_800_000L;
        Notification old = new Notification.Builder(app, "sample").setContentTitle("支付宝")
                .setContentText("付款成功22元").setWhen(twoDaysAgo).build();
        StatusBarNotification expired = event(PaymentParser.ALIPAY, 102, old, twoDaysAgo);
        String scan = listener.get().inspectRecent(new StatusBarNotification[]{current, expired}, now);
        assertTrue(scan, scan.contains("支付宝 0 条，微信 1 条"));
        listener.get().inspectRecent(new StatusBarNotification[]{current}, now);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!CaptureStatus.lastEvent(app, PaymentParser.WECHAT).contains("已处理过") && System.nanoTime() < deadline)
            Thread.sleep(20);
        YearMonth month = YearMonth.from(java.time.Instant.ofEpochMilli(when).atZone(ZoneId.systemDefault()));
        List<Store.Entry> entries = store.month(month.getYear(), month.getMonthValue());
        assertEquals(1, entries.size());
        assertEquals(2850L, entries.get(0).cents);
        assertEquals(0, manager.getActiveNotifications().length);
        assertTrue(CaptureStatus.lastEvent(app, PaymentParser.ALIPAY).contains("还没收到"));
    }

    @Test public void missingAmountLeavesAnExplanationThatSurvivesLaterChatMessages() {
        long now = System.currentTimeMillis();
        post(PaymentParser.WECHAT, "微信支付", "支付成功，请查看付款详情", 1, now);
        post(PaymentParser.WECHAT, "朋友", "晚饭见", 2, now + 1000);
        String summary = CaptureStatus.lastEvent(app, PaymentParser.WECHAT);
        assertTrue(summary, summary.contains("未能确定金额"));
        assertFalse(summary.contains("晚饭见"));
        assertFalse(summary.contains("朋友"));
        assertTrue(summary.contains("最近交易凭证"));
    }

    private static long millis(int year, int month, int day) {
        return LocalDate.of(year, month, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private void post(String pkg, String title, String body, int id, long when) {
        Notification sample = new Notification.Builder(app, "sample")
                .setSmallIcon(R.drawable.ic_receipt).setContentTitle(title)
                .setContentText(body).setWhen(when).build();
        listener.get().onNotificationPosted(event(pkg, id, sample, when));
    }

    private StatusBarNotification event(String pkg, int id, Notification sample, long when) {
        return new StatusBarNotification(pkg, pkg, id, null, 1, 1, 0, sample, Process.myUserHandle(), when);
    }
}
