package cn.suibi.ledger;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ReceiptNotificationTest {
    private static final String WX = PaymentParser.WECHAT;
    private static final String ALI = PaymentParser.ALIPAY;
    private static final long POSTED = 99_000L;

    @Test public void expandedTitleAndBodyRetainStatusAndDeduplicateCompactText() {
        Notification plain = builder("微信支付", "付款金额：28.50元")
                .setStyle(new Notification.BigTextStyle().setBigContentTitle("支付成功")
                        .bigText("付款金额：28.50元\n订单号：ABC0000123")).build();
        ReceiptNotification result = read(WX, plain);
        assertEquals("微信支付", result.title);
        assertEquals("支付成功\n付款金额：28.50元\n订单号：ABC0000123", result.body);
        assertEquals(2850, payment(WX, result).cents);
        assertEquals(1000, result.eventTime);
    }

    @Test public void inboxKeepsLabeledDetailsAndRejectsRepeatedPaymentsOfSameValue() {
        Notification good = builder("支付宝", "").setStyle(new Notification.InboxStyle()
                .addLine("支付成功").addLine("实付金额：12.30元").addLine("商户：食堂")).build();
        assertEquals(1230, payment(ALI, read(ALI, good)).cents);
        Notification ambiguous = builder("支付宝", "支付成功4元").setStyle(new Notification.InboxStyle()
                .addLine("支付成功4元").addLine("支付成功4元")).build();
        assertSkipped(read(ALI, ambiguous));
        Notification withSeparateReceipt = builder("支付宝", "").setStyle(new Notification.InboxStyle()
                .addLine("付款成功 19.00元").addLine("实付金额：5.00元")).build();
        assertSkipped(read(ALI, withSeparateReceipt));
    }

    @Test public void parcelledLegacyConversationSelectsNewestMessageAndItsTimestamp() {
        Notification n = builder("微信支付", "支付成功 68元").setStyle(
                new Notification.MessagingStyle("我")
                        .addMessage("支付成功 68元", 1000, "微信支付")
                        .addMessage("支付成功 17.10元", 3000, "微信支付")).build();
        ReceiptNotification result = read(WX, n);
        assertEquals(1710, payment(WX, result).cents);
        assertEquals(3000, result.eventTime);
        assertFalse(result.body.contains("68"));
    }

    @Test public void expandedRefundReceiptUsesRefundAmountAndIgnoresOriginalPaymentAmount() {
        Notification n = builder("微信支付", "").setStyle(new Notification.InboxStyle()
                .addLine("退款已到账").addLine("原支付金额：55.00元")
                .addLine("退款金额：5.00元").addLine("退款单号：RF00000010")).build();
        PaymentParser.Payment refund = payment(WX, read(WX, n));
        assertTrue(refund.refund);
        assertEquals(500, refund.cents);
    }

    @Test @Config(sdk = 35)
    public void nativeMessageDecoderAllowsNullSenderOnlyWithServiceIdentity() {
        Notification n = builder("微信", "").build();
        n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, new Parcelable[]{
                message(null, "付款成功9.80元", 2200)});
        assertSkipped(read(WX, n));
        n.extras.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "微信支付");
        ReceiptNotification valid = read(WX, n);
        assertEquals(980, payment(WX, valid).cents);
        assertEquals(2200, valid.eventTime);
        n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, new Parcelable[]{
                message("同事", "付款成功9.80元", 2300)});
        assertSkipped(read(WX, n));
    }

    @Test public void ignoresGroupsChatSummariesAndUnrelatedApps() {
        Notification n = builder("微信支付", "付款成功58.00元").build();
        assertSkipped(read("com.example.unrelated", n));
        n.flags |= Notification.FLAG_GROUP_SUMMARY;
        assertSkipped(read(WX, n));
        n.flags &= ~Notification.FLAG_GROUP_SUMMARY;
        n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true);
        assertSkipped(read(WX, n));
        n.extras.remove(Notification.EXTRA_IS_GROUP_CONVERSATION);
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "微信 [3条消息]");
        assertSkipped(read(WX, n));
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "小李");
        // Plain apps use the title validation in PaymentParser.
        ReceiptNotification chat = read(WX, n);
        assertNull(PaymentParser.parse(WX, chat.title, chat.body));
    }

    @Test public void retainsRealPaymentTitleWhenBodyContainsOnlyAmount() {
        Notification n = builder("支付成功", "¥16.20").setWhen(0).build();
        ReceiptNotification result = read(ALI, n);
        assertEquals(1620, payment(ALI, result).cents);
        assertEquals(POSTED, result.eventTime);
    }

    @Test public void alipayExpandedReceiptSurvivesNeutralCompactTitleAndText() {
        Notification n = builder("新消息", "通知详情：点击查看")
                .setStyle(new Notification.BigTextStyle().setBigContentTitle("支付成功").bigText("￥16.20"))
                .build();
        assertEquals(1620, payment(ALI, read(ALI, n)).cents);
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "小周");
        assertNoPayment(ALI, n);
    }

    @Test public void anchoredLegacyTickerCarriesAlipayReceiptWithoutACompactBody() {
        Notification signed = builder("", "").setTicker("支付宝：支付成功 9.80元").build();
        assertEquals(980, payment(ALI, read(ALI, signed)).cents);
        assertEquals(640, payment(ALI, read(ALI, builder("", "").setTicker("支付成功 6.40元").build())).cents);
        assertEquals(1250, payment(ALI, read(ALI, builder("支付成功", "").setTicker("￥12.50").build())).cents);
        assertNoPayment(ALI, builder("", "").setTicker("小周：支付成功 9.80元").build());
        assertNoPayment(ALI, builder("小周", "").setTicker("支付宝：支付成功 9.80元").build());
        assertNoPayment(ALI, builder("支付宝", "").setCategory(Notification.CATEGORY_MESSAGE)
                .setTicker("支付成功 9.80元").build());
        assertNoPayment(ALI, builder("支付宝", "支付失败").setTicker("支付宝：支付成功 9.80元").build());
        assertNoPayment(WX, signed);
    }

    @Test public void inboxSupportsStandaloneCurrencyButRejectsContactsAndRepeatedRows() {
        Notification n = builder("支付宝", "").setStyle(new Notification.InboxStyle().addLine("支付成功")
                .addLine("￥16.20").addLine("收款方：食堂")).build();
        assertEquals(1620, payment(ALI, read(ALI, n)).cents);
        assertNoPayment(ALI, builder("支付宝", "").setStyle(new Notification.InboxStyle()
                .addLine("小周").addLine("实付金额：16.20元")).build());
        assertNoPayment(ALI, builder("支付宝", "").setStyle(new Notification.InboxStyle()
                .addLine("支付成功").addLine("￥16.20").addLine("￥16.20")).build());
    }

    @Test public void independentReceiptsMustAgreeButDiscountAndOriginalPriceAreNotPayments() {
        Notification conflict = builder("支付宝", "支付成功 18.50元").setStyle(new Notification.BigTextStyle()
                .bigText("实付金额：12.30元")).build();
        assertNoPayment(ALI, conflict);
        assertNoPayment(ALI, builder("支付成功 18.50元", "实付金额：12.30元").build());
        assertNoPayment(ALI, builder("支付宝", "支付成功 18.50元")
                .setTicker("支付宝：退款成功 18.50元").build());
        assertNoPayment(ALI, builder("支付宝", "支付成功 12.30元\n订单号：ORDER111")
                .setStyle(new Notification.BigTextStyle().bigText("支付成功 12.30元\n订单号：ORDER222")).build());
        Notification discount = builder("支付宝", "订单金额：18.50元，优惠金额：6.20元")
                .setStyle(new Notification.BigTextStyle().bigText("支付成功\n实付金额：12.30元")).build();
        assertEquals(1230, payment(ALI, read(ALI, discount)).cents);
        Notification same = builder("支付宝", "支付成功 18.50元").setStyle(new Notification.BigTextStyle()
                .bigText("实付金额：18.50元\n订单号：ORDER111")).build();
        assertEquals("ORDER111", payment(ALI, read(ALI, same)).order);
        Notification privateChat = builder("支付宝", "实付金额：12.30元").build();
        privateChat.extras.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "小周");
        assertNoPayment(ALI, privateChat);
    }

    private static void assertNoPayment(String pkg, Notification notification) {
        ReceiptNotification receipt = read(pkg, notification);
        assertTrue(receipt.skipReason != null || PaymentParser.parse(pkg, receipt.title, receipt.body) == null);
    }

    private static final String DEBIT = "你有一笔0.95元的支出 ，xxxxx";

    @Test public void reportedAlipayTradeReminderSurvivesGroupSummaryInSplitAndCombinedFields() {
        for (Notification n : new Notification[]{
                builder("交易提醒", DEBIT).build(),
                builder("支付宝", "交易提醒，" + DEBIT).build(),
                builder("交易提醒，" + DEBIT, "").build(),
                builder("交易提醒", "你有一笔0.95元的支出").setStyle(new Notification.BigTextStyle().bigText(DEBIT)).build()
        }) {
            n.flags |= Notification.FLAG_GROUP_SUMMARY;
            ReceiptNotification result = read(ALI, n);
            assertNull(result.skipReason);
            assertEquals(95, payment(ALI, result).cents);
            assertEquals(1000, result.eventTime);
            assertEquals("你有一笔0.95元的支出,xxxxx", ReceiptNotification.alipayDebitText(result.title, result.body));
        }
        ReceiptNotification child = read(ALI, builder("支付宝", "交易提醒，" + DEBIT).build());
        assertEquals(95, payment(ALI, child).cents);
        assertEquals(95, payment(ALI, read(ALI, builder("交易提醒，" + DEBIT, "").build())).cents);
        assertEquals(ReceiptNotification.alipayDebitText("交易提醒", DEBIT),
                ReceiptNotification.alipayDebitText(child.title, child.body));
        assertNotEquals(ReceiptNotification.alipayDebitText("交易提醒", DEBIT),
                ReceiptNotification.alipayDebitText("交易提醒", "你有一笔0.95元的支出，其他商户"));
    }

    @Test public void groupSummaryRejectsRepeatedEqualPaymentsConflictsCountsChatAndRefund() {
        Notification[] unsafe = {
                builder("支付宝", DEBIT).build(),
                builder("小周", "交易提醒，" + DEBIT).build(),
                builder("交易提醒", "退款成功 0.95元").build(),
                builder("交易提醒", DEBIT + "，该笔交易已撤销").build(),
                builder("交易提醒", DEBIT).setNumber(2).build(),
                builder("交易提醒", DEBIT).setStyle(new Notification.BigTextStyle().bigText(DEBIT)
                        .setSummaryText("2条未读消息")).build(),
                builder("交易提醒", DEBIT + "\n" + DEBIT).build(),
                builder("交易提醒", DEBIT).setStyle(new Notification.InboxStyle()
                        .addLine(DEBIT).addLine(DEBIT)).build(),
                builder("交易提醒", DEBIT).setStyle(new Notification.BigTextStyle()
                        .bigText("你有一笔0.95元的支出，其他商户")).build()
        };
        for (Notification n : unsafe) {
            n.flags |= Notification.FLAG_GROUP_SUMMARY;
            assertSkipped(read(ALI, n));
        }
    }

    @Test @Config(sdk = 35)
    public void groupMarkedConversationRequiresOneDirectMessageFromTheTradeService() {
        Notification n = builder("交易提醒", DEBIT).setCategory(Notification.CATEGORY_MESSAGE).build();
        n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true);
        assertSkipped(read(ALI, n));
        n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, new Parcelable[]{message("交易提醒", DEBIT, 3200)});
        ReceiptNotification single = read(ALI, n);
        assertNull(single.skipReason);
        assertEquals(95, payment(ALI, single).cents);
        assertEquals(3200, single.eventTime);
        n.extras.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "同事群");
        assertSkipped(read(ALI, n));
        n.extras.remove(Notification.EXTRA_CONVERSATION_TITLE);
        n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, new Parcelable[]{message("小周", DEBIT, 3200)});
        assertSkipped(read(ALI, n));
        n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, new Parcelable[]{message(null, DEBIT, 3200)});
        assertSkipped(read(ALI, n));
        n.extras.putParcelableArray(Notification.EXTRA_MESSAGES, new Parcelable[]{
                message("交易提醒", DEBIT, 3000), message("交易提醒", DEBIT, 3200)});
        assertSkipped(read(ALI, n));
    }

    @Test public void groupConversationBitAloneRequiresABareServiceTitleAndNoChatMetadata() {
        for (Notification n : new Notification[]{builder("交易提醒", DEBIT).build(),
                builder("支付宝", DEBIT).setStyle(new Notification.BigTextStyle()
                        .setBigContentTitle("交易提醒").bigText(DEBIT)).build()}) {
            n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true);
            assertEquals(95, payment(ALI, read(ALI, n)).cents);
        }
        for (Notification n : new Notification[]{builder("支付宝", "交易提醒，" + DEBIT).build(),
                builder("小周", "交易提醒，" + DEBIT).build(),
                builder("交易提醒", DEBIT).addPerson("tel:10000").build()}) {
            n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true);
            assertSkipped(read(ALI, n));
        }
        Notification styled = builder("交易提醒", DEBIT).build();
        styled.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true);
        styled.extras.putString(Notification.EXTRA_TEMPLATE, Notification.MessagingStyle.class.getName());
        assertSkipped(read(ALI, styled));
    }

    @Test public void supplementalGroupFieldsCanLabelTheSingleReceiptOrDiscloseMultipleEvents() {
        Notification n = builder("支付宝", DEBIT).setSubText("交易提醒").setNumber(1)
                .setStyle(new Notification.BigTextStyle().bigText(DEBIT).setSummaryText("1条新消息")).build();
        n.flags |= Notification.FLAG_GROUP_SUMMARY;
        assertEquals(95, payment(ALI, read(ALI, n)).cents);
        n.extras.putCharSequence(Notification.EXTRA_SUB_TEXT, "交易提醒，另有2条未读消息");
        assertSkipped(read(ALI, n));
        n.extras.putCharSequence(Notification.EXTRA_SUB_TEXT, "交易提醒");
        n.extras.putCharSequence(Notification.EXTRA_SUMMARY_TEXT, "你有一笔2.95元的支出，其他商户");
        assertSkipped(read(ALI, n));
        // A standalone child can also carry an app-wide numeric badge.
        assertEquals(95, payment(ALI, read(ALI, builder("交易提醒", DEBIT).setNumber(8).build())).cents);
    }

    @Test public void reportedScreenshotKeepsOneDebitAcrossHuabeiPointsViews() {
        String prefix = "你有一笔6.80元的支出，点击领取2个支付宝积分。使用花呗支付，确认收货的订单";
        String visible = prefix + "…";
        // Representative expanded text. The supplied screenshot ends at the ellipsis above.
        String full = prefix + "预计在确认收货后2个工作日内发放积分。";
        assertEquals(680, payment(ALI, read(ALI, builder("交易提醒", visible).build())).cents);
        for (int flag : new int[]{0, Notification.FLAG_GROUP_SUMMARY}) {
            Notification n = builder("交易提醒", visible).setStyle(new Notification.BigTextStyle().bigText(full)).build();
            n.flags |= flag;
            ReceiptNotification result = read(ALI, n);
            assertEquals(680, payment(ALI, result).cents);
            assertEquals(full, result.body);
            n.extras.putCharSequence(Notification.EXTRA_BIG_TEXT, full.replace("6.80元", "6.90元"));
            assertNoPayment(ALI, n);
        }
        Notification summaryOnly = builder("交易提醒", visible).build();
        summaryOnly.flags |= Notification.FLAG_GROUP_SUMMARY;
        ReceiptNotification summary = read(ALI, summaryOnly);
        assertEquals(680, payment(ALI, summary).cents);
        String key = ReceiptNotification.alipayDebitText(summary.title, summary.body);
        assertFalse(key.isEmpty());
        assertEquals(key, ReceiptNotification.alipayDebitText("交易提醒", full));
        assertEquals(key, ReceiptNotification.alipayDebitText("交易提醒", full.replace("2个支付宝积分", "3个支付宝积分")));
    }

    @Test public void unrelatedCopyCanVaryWhileSeparateDebitsAndMerchantEvidenceRemainDistinct() {
        String headline = "你有一笔6.80元的支出";
        String compact = headline + "，下一次出行可查看附近路线。";
        String expanded = headline + "，今日有满30元减5元的优惠可供查看。";
        for (int flag : new int[]{0, Notification.FLAG_GROUP_SUMMARY}) {
            Notification n = builder("交易提醒", compact).setStyle(
                    new Notification.BigTextStyle().bigText(expanded)).build();
            n.flags |= flag;
            assertEquals(680, payment(ALI, read(ALI, n)).cents);
            n.extras.putCharSequence(Notification.EXTRA_TEXT, compact + "商户：东门书店");
            n.extras.putCharSequence(Notification.EXTRA_BIG_TEXT, expanded + "商家：西街超市");
            assertNoPayment(ALI, n);
            n.extras.putCharSequence(Notification.EXTRA_TEXT, headline);
            n.extras.putCharSequence(Notification.EXTRA_BIG_TEXT, headline + "，你还有一笔6.80元的支出");
            assertNoPayment(ALI, n);
        }
        assertEquals(ReceiptNotification.alipayDebitText("交易提醒", compact),
                ReceiptNotification.alipayDebitText("交易提醒", expanded));
        assertNotEquals(ReceiptNotification.alipayDebitText("交易提醒", headline + "，商户：星巴克"),
                ReceiptNotification.alipayDebitText("交易提醒", headline + "，商户：瑞幸"));
        Notification separateFooter = builder("交易提醒", headline).setStyle(new Notification.BigTextStyle()
                .bigText(headline).setSummaryText("今日有满30元减5元的优惠可供查看。")).build();
        separateFooter.flags |= Notification.FLAG_GROUP_SUMMARY;
        assertEquals(680, payment(ALI, read(ALI, separateFooter)).cents);
        separateFooter.extras.putCharSequence(Notification.EXTRA_SUMMARY_TEXT, "实付金额：9.80元");
        assertSkipped(read(ALI, separateFooter));
        separateFooter.extras.putCharSequence(Notification.EXTRA_SUMMARY_TEXT, "小周：我已付款");
        assertSkipped(read(ALI, separateFooter));
    }

    @Test public void aCategoryMessageSummaryWithNoChatMetadataCanUseItsOfficialTitle() {
        Notification n = builder("交易提醒", "你有一笔6.80元的支出，进入首页可查看附近门店的活动。")
                .setCategory(Notification.CATEGORY_MESSAGE).build();
        n.flags |= Notification.FLAG_GROUP_SUMMARY;
        assertEquals(680, payment(ALI, read(ALI, n)).cents);
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "小周");
        assertSkipped(read(ALI, n));
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "交易提醒");
        n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true);
        assertSkipped(read(ALI, n));
    }

    private static PaymentParser.Payment payment(String pkg, ReceiptNotification result) {
        assertNull(result.skipReason, result.skipReason);
        PaymentParser.Payment payment = PaymentParser.parse(pkg, result.title, result.body);
        assertNotNull(payment);
        return payment;
    }

    private static void assertSkipped(ReceiptNotification result) {
        assertNotNull(result.skipReason);
        assertEquals("", result.title);
        assertEquals("", result.body);
    }

    private static Bundle message(String sender, String text, long time) {
        Bundle message = new Bundle();
        if (sender != null) message.putCharSequence("sender", sender);
        message.putLong("time", time);
        message.putCharSequence("text", text);
        return message;
    }

    private static Notification.Builder builder(String title, String body) {
        return new Notification.Builder(RuntimeEnvironment.getApplication(), "test")
                .setContentTitle(title).setContentText(body).setSmallIcon(R.drawable.ic_receipt)
                .setWhen(1000);
    }

    private static ReceiptNotification read(String pkg, Notification n) {
        Parcel parcel = Parcel.obtain();
        try {
            n.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ReceiptNotification.read(pkg, Notification.CREATOR.createFromParcel(parcel), POSTED);
        } finally {
            parcel.recycle();
        }
    }
}
