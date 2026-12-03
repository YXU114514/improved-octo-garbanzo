package cn.suibi.ledger;

/** Synthetic notifications covering the documented inputs; no customer data are used here. */
public final class PaymentParserCheck {
    private static final String WX = PaymentParser.WECHAT;
    private static final String ALI = PaymentParser.ALIPAY;
    private static int count;
    private static int diagnosticCount;
    private static int refundCount;

    private static void amount(String pkg, String title, String body, long expected) {
        PaymentParser.Payment result = PaymentParser.parse(pkg, title, body);
        long actual = result == null ? -1 : result.cents;
        if (actual != expected) throw new AssertionError(title + " " + body + " => " + actual + ", expected " + expected);
        if (result != null && result.refund) throw new AssertionError("expense classified as refund: " + body);
        count++;
    }

    private static PaymentParser.Payment refund(String pkg, String title, String body, long cents) {
        PaymentParser.Payment result = PaymentParser.parse(pkg, title, body);
        if (result == null || !result.refund || result.cents != cents || !PaymentParser.looksLikeReceipt(pkg, title, body)) {
            throw new AssertionError("expected a refund of " + cents + " cents: " + title + " / " + body);
        }
        refundCount++;
        return result;
    }

    private static void receipt(String pkg, String title, String body, boolean expected) {
        if (PaymentParser.looksLikeReceipt(pkg, title, body) != expected) {
            throw new AssertionError("receipt indication: " + title + " " + body);
        }
        if (PaymentParser.parse(pkg, title, body) != null) {
            throw new AssertionError("ambiguous or irrelevant notification booked: " + title + " " + body);
        }
        diagnosticCount++;
    }

    public static void main(String[] args) {
        amount(WX, "微信支付", "支付成功：￥12.35", 1235);
        amount(WX, "微信支付", "￥28.50 支付成功", 2850);
        amount(WX, "微信支付", "支付金额：￥28.50", 2850);
        amount(WX, "微信支付", "你向便利店付款28.50元", 2850);
        amount(WX, "微信支付", "你已支付￥28.50", 2850);
        amount(WX, "微信支付", "支付成功￥28.50，感谢使用", 2850);
        amount(WX, "微信支付", "支付成功￥28.50.", 2850);
        amount(WX, "微信支付", "支付成功￥1,428.50。", 142850);
        amount(WX, "微信支付", "支付成功￥28.50.123", -1);
        amount(WX, "微信支付", "支付成功￥28,50，感谢使用", -1);
        amount(WX, "微信支付", "实付金额：28.50", 2850);
        amount(ALI, "支付宝", "实付金额：0.01。", 1);
        amount(WX, "微信支付", "实付金额：28.500", -1);
        amount(WX, "微信支付", "实付金额：28.50，优惠券另计", -1);
        amount(WX, "微信支付：支付成功 ￥28.50", "", 2850);
        amount(ALI, "支付宝", "你已成功付款28.50元", 2850);
        amount(WX, "微信支付", "你已向小食堂付款 18元", 1800);
        amount(WX, "微信", "微信支付：支付凭证\n交易金额：0.01 元", 1);
        amount(WX, "微信支付凭证", "交易金额：￥1,280.80", 128080);
        amount(ALI, "支付宝", "您已成功付款 25.8元", 2580);
        amount(ALI, "支付宝", "您在书店消费了 20.00元", 2000);
        amount(ALI, "付款成功", "￥15.00", 1500);
        amount(ALI, "支付成功", "原价31元，优惠3元，实际支付金额：28元", 2800);
        amount(ALI, "支付成功", "支付10元，原价20元", -1);
        amount(ALI, "支付宝", "支付宝优惠券18元，快来领取", -1);
        amount(WX, "张同学", "支付成功：12.35元", -1);
        amount(WX, "微信", "张同学：支付成功：12.35元", -1);
        amount(ALI, "好友消息", "支付成功：12元", -1);
        amount("com.example.other", "微信支付", "支付成功：88元", -1);
        refund(WX, "微信支付", "支付成功：已退款18元", 1800);
        amount(ALI, "支付宝", "收款成功，到账80元", -1);
        amount(ALI, "支付宝", "支付失败：10元", -1);
        amount(WX, "微信支付", "支付凭证：交易金额8元，实际付款0元", -1);
        amount(ALI, "支付宝", "已支付，余额1200元", -1);
        amount(WX, "微信支付", "支付成功，支付金额12元，手续费2元", -1);
        amount(WX, "微信支付", "支付成功：￥12.345元", -1);
        amount(WX, "微信支付", "支付成功：￥2,70.50", -1);
        amount(WX, "微信支付", "支付成功：120日元", -1);
        amount(ALI, "支付成功", "实付10元，实际支付12元", -1);
        amount(WX, "微信支付：微信支付凭证", "付款金额 ￥15.60\n收款方：便利店", 1560);
        amount(WX, "微信支付", "商户名称：食堂\n支付金额：￥12.80", 1280);
        amount(WX, "微信支付通知", "交易金额 人民币 7.2元\n商户：公交", 720);
        amount(WX, "微信", "【微信支付】微信支付凭证\n商户名称：超市\n￥38.20", 3820);
        amount(WX, "微信", "[微信支付] 付款金额：￥39.40", 3940);
        amount(WX, "微信", "微信支付凭证\n金额：￥7.80", 780);
        amount(WX, "微信支付成功", "金额：12.30元", 1230);
        amount(WX, "微信支付", "支付成功，28.50元", 2850);
        amount(WX, "微信支付", "支付成功，￥28.50", 2850);
        amount(WX, "微信支付", "28.50元，支付成功", 2850);
        amount(ALI, "支付宝", "你已在​便利店消费12.60元", 1260);
        amount(ALI, "支付宝", "你已向早餐铺成功付款10.00元", 1000);
        amount(ALI, "支付宝", "付款3.80元", 380);
        amount(ALI, "支付宝", "付款3.80元，商户：公交", 380);
        amount(ALI, "支付宝", "实付 ¥9.90", 990);
        amount(ALI, "支付宝", "实付：9.90", 990);
        amount(ALI, "支付宝", "实付金额：9.90\n原价12元", 990);
        amount(ALI, "支付成功 ¥88.80", "付款方式：零钱", 8880);
        amount(ALI, "付款成功，￥68.18", null, 6818);
        amount(ALI, "你已在便利店消费22.22元", "", 2222);
        // Personal outlays may place the amount before or after 支出. Only accept a single posted debit.
        amount(ALI, "支付宝", "你有一笔 88.00 元的支出，点此查看详情", 8800);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出 ，xxxxx", 95);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出 ，商户：社区便利店", 95);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出，社区便利店，点此查看账单详情", 95);
        // The phone screenshot ends after 订单. The longer footer below is a synthetic expansion.
        String points = "你有一笔6.80元的支出，点击领取2个支付宝积分";
        String folded = points + "。使用花呗支付，确认收货的订单…";
        String expanded = points + "。使用花呗支付，确认收货的订单预计在确认收货后2个工作日内发放积分。";
        String creditTime = points + "。本次支付宝积分预计在12月4日12:00到账。";
        String headline = "你有一笔6.80元的支出";
        String huabei = points + "。使用花呗支付，确认收货的订单";
        for (String body : new String[]{points, folded, expanded, creditTime, headline + "，领取2元红包。",
                headline + "；会员活动规则已更新：每消费100元能兑换3元券。",
                headline + "，例如支付成功100元可获得积分。", headline + "。退款成功后积分将被收回。",
                huabei + "订单金额9.90元。",
                huabei + "请领取红包。", huabei + "，商户名称：社区便利店"}) {
            amount(ALI, "交易提醒", body, 680);
            if (!PaymentParser.isAlipaySingleDebit("交易提醒", body)) throw new AssertionError(body);
            if (!headline.equals(PaymentParser.alipayDebitHeadline("交易提醒", body))) throw new AssertionError(body);
        }
        amount(ALI, "支付宝交易提醒", folded, 680);
        amount(ALI, "张同学", folded, -1);
        amount(ALI, "支付助手", folded, -1);
        amount(WX, "交易提醒", folded, -1);
        for (String rejected : new String[]{
                "点击领取2个支付宝积分。使用花呗支付，确认收货的订单可获得积分。",
                "使用花呗支付6.80元可领取2个支付宝积分。", huabei + "退款成功6.80元。",
                huabei + "另有支出7.00元。", huabei + "支付未完成。", huabei + "，本笔交易已撤销。",
                points + "。支付成功6.80元", headline + "，另有一笔3元的支出。", headline + "。本笔尚未付款。",
                headline + "。共2条交易提醒。",
                "你有一笔6.80元的支出待确认", "你有一笔6.80元的支出计划，领取2个支付宝积分。",
                points + "\n" + points, "同事：" + folded, "你有一笔未完成的支出6.80元，点击领取2个支付宝积分"}) {
            amount(ALI, "交易提醒", rejected, -1);
            if (PaymentParser.isAlipaySingleDebit("交易提醒", rejected)) throw new AssertionError(rejected);
            if (!PaymentParser.alipayDebitHeadline("交易提醒", rejected).isEmpty()) throw new AssertionError(rejected);
        }
        amount(ALI, "支付宝", "您有一笔￥1,023.45的支出。点击查看账单详情", 102345);
        amount(ALI, "支付宝", "你有一笔支出，金额为12.34元。", 1234);
        amount(ALI, "你有一笔支出", "￥12.34，点击查看账单详情", 1234);
        amount(ALI, "你有一笔12.34元的支出", "点击查看账单详情", 1234);
        amount(ALI, "付款成功", "付款成功￥3.00 (AB)商户", 300);
        amount(ALI, "支付宝", "你已成功付款12.34元，点击查看账单详情", 1234);
        amount(ALI, "支付宝", "你已在便利店支付12.34元", 1234);
        amount(ALI, "支付助手", "你有一笔12.34元的支出", 1234);
        amount(ALI, "支付助手", "你已在便利店支付12.34元", 1234);
        amount(ALI, "支付消息", "您已成功付款12.34元，点击查看账单详情", 1234);
        amount(ALI, "支付宝支付消息", "你已向便利店成功付款￥12.34", 1234);
        amount(ALI, "支付助手：你已成功付款12.34元", "点击查看账单详情", 1234);
        amount(ALI, "支付宝", "支付助手：你有一笔12.34元的支出", 1234);
        amount(ALI, "支付宝支付助手", "支付宝\n你有一笔12.34元的支出", 1234);
        amount(ALI, "支付助手", "你有一笔12.34元的收入，点此查看详情", -1);
        amount(ALI, "支付消息", "好友向你付款12.34元，点此查看详情", -1);
        amount(ALI, "支付助手", "你有一笔转账支出12.34元", -1);
        amount(ALI, "支付消息", "你有一笔预计支出12.34元", -1);
        amount(ALI, "支付助手", "你有一笔12.34元的支出待确认", -1);
        amount(ALI, "支付助手", "你已在应用中设置每月自动支付12.34元", -1);
        amount(ALI, "支付助手", "你有一笔12.34元的支出，点击领取同额奖励", -1);
        amount(ALI, "支付助手", "退款成功12.34元", -1);
        amount(ALI, "支付助手", "上次付款12.34元，今天继续吗", -1);
        amount(ALI, "支付助手", "老王：你有一笔12.34元的支出", -1);
        amount(ALI, "支付宝", "你有一笔 12.345 元的支出，点此查看详情", -1);
        amount(ALI, "支付宝", "你有一笔12.34元的支出，金额另计2元", -1);
        amount(ALI, "支付宝", "你有一笔 12.34 美元的支出", -1);
        amount(ALI, "支付宝", "你有一笔未完成的支出12.34元", -1);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出，另有2笔支出", -1);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出，手续费0.95元", 95);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出，交易预计明天完成", -1);
        amount(ALI, "交易提醒", "你有一笔0.95元的支出，领取支付奖励", 95);
        if (!PaymentParser.isAlipaySingleDebit("交易提醒", "你有一笔0.95元的支出 ，xxxxx")
                || PaymentParser.isAlipaySingleDebit("交易提醒", "你有一笔0.95元的支出\n你有一笔0.95元的支出")
                || PaymentParser.isAlipaySingleDebit("交易提醒", "你有一笔0.95元的支出，等2笔")
                || PaymentParser.isAlipaySingleDebit("交易提醒", "退款成功0.95元")
                || PaymentParser.isAlipaySingleDebit("交易提醒", "你有一笔0.95元的支出，退款成功")
                || !PaymentParser.isAlipaySingleDebit("交易提醒", "你有一笔0.95元的支出，原价已更新")
                || PaymentParser.isAlipaySingleDebit("张同学", "你有一笔0.95元的支出 ，xxxxx")
                || PaymentParser.isAlipaySingleDebit("交易提醒", "支付成功12元")) {
            throw new AssertionError("summary requires exactly one personal Alipay debit sentence");
        }
        amount(ALI, "支付助手", "[3条消息]你有一笔12.34元的支出", -1);
        amount(ALI, "小王", "你有一笔12.34元的支出，点此查看详情", -1);
        amount(WX, "支付助手", "你有一笔12.34元的支出", -1);
        amount(WX, "微信支付", "你有一笔12.34元的支出", -1);
        amount("com.eg.android.alipaygphone", "支付助手", "你有一笔12.34元的支出", -1);
        amount(ALI, "消费凭证", "商户：文具店\n5元", 500);
        amount(ALI, "支付宝", "支付成功，订单金额66元，实际支付：未知", -1);
        amount(ALI, "支付成功", "实付：10.10\n实际支付：¥20.10", -1);
        amount(ALI, "支付宝", "实付金额：0.00", -1);
        amount(WX, "微信支付", "支付金额：-￥12.00元", -1);
        receipt(WX, "微信支付", "微信支付凭证\n点开查看详情", true);
        receipt(WX, "微信支付", "付款金额：**.**", true);
        receipt(ALI, "支付宝", "支付成功，优惠2元，原价12元", true);
        receipt(ALI, "支付宝", "实付金额：￥1,2.50", true);
        receipt(WX, "微信支付", "支付金额：8元，交易金额：80元", true);
        receipt(WX, "微信", "收到一条新消息", false);
        receipt(WX, "同事", "微信支付凭证：付款99元", false);
        receipt(WX, "微信支付", "[3条消息] 群友：付款成功55元", false);
        receipt(WX, "微信支付", "某个群聊: 支付成功22元", false);
        receipt(ALI, "支付宝", "小王：支付成功23元", false);
        receipt(ALI, "支付宝", "张同学向你付款20元，支付成功", false);
        receipt(ALI, "支付宝", "你已充值成功，付款金额￥50.00", false);
        receipt(WX, "微信支付", "收款提醒\n付款金额￥15.50", false);
        receipt(ALI, "支付宝", "收款码交易成功\n实付33元", false);
        receipt(ALI, "支付宝", "付款金额：40元，交易未完成", false);
        receipt(WX, "微信支付", "你有一张优惠券价值8元", false);
        receipt(ALI, "支付宝", "请付款5.00元", false);
        receipt("android", "支付宝", "支付成功 12.00元", false);
        refund(WX, "微信支付", "退款到账通知\n原支付金额：100.00元\n本次退款金额：20.00元\n退款已到账", 2000);
        refund(WX, "微信", "微信支付退款到账通知\n退款金额：¥8.25", 825);
        refund(WX, "微信支付退款到账通知", "退款金额：人民币 11.05元", 1105);
        refund(ALI, "支付宝", "退款成功，退款金额：￥3.20", 320);
        refund(ALI, "支付宝", "退款成功 39.00元", 3900);
        refund(ALI, "支付宝", "您申请的退款已到账，退款金额：18.50元", 1850);
        refund(ALI, "退款成功", "￥39.00", 3900);
        refund(ALI, "退款到账通知", "￥8.88", 888);
        refund(ALI, "退款到账通知", "8.88元", 888);
        refund(WX, "微信支付退款到账通知", "￥8.88", 888);
        refund(WX, "微信支付", "退款到账通知\n9.90元已退还至您的微信零钱", 990);
        refund(ALI, "支付宝退款通知", "退款金额9.90元已原路退回", 990);
        refund(ALI, "支付宝", "原支付金额100元，押金退款20元已到账微信零钱", 2000);
        refund(WX, "微信支付", "先用后付退款到账通知\n原实付金额：￥80.00\n退款金额5元已退还至您的银行卡", 500);
        refund(ALI, "支付宝退款通知", "你已收到商家退款2.25元", 225);
        refund(ALI, "支付宝", "退款已完成，原订单88元，部分退款金额：¥4.00", 400);
        refund(ALI, "退款成功", "原支付80元，退款金额8.50元，实退金额¥6.50，抵扣2元", 650);
        refund(ALI, "退款成功", "退款金额8.50元\n实退金额：6.50", 650);
        refund(ALI, "支付宝", "3.20元的退款已到账", 320);
        receipt(ALI, "支付宝", "已提交退款申请，退款金额20元", false);
        receipt(ALI, "支付宝", "退款申请成功，退款金额20元", false);
        receipt(WX, "微信支付", "退款申请已受理，预计到账20元", false);
        receipt(WX, "微信支付", "商家同意退款申请，退款金额20元", false);
        receipt(ALI, "支付宝", "商家同意退款，预计到账20元", false);
        receipt(ALI, "支付宝", "退款未成功，退款金额20元", false);
        receipt(ALI, "退款到账通知", "退款尚未到账，退款金额18元", false);
        receipt(ALI, "退款到账通知", "退款并未到账，退款金额18元", false);
        receipt(WX, "微信支付", "退款没有到账，退款金额18元", false);
        receipt(ALI, "支付宝", "未退款成功，退款金额18元", false);
        receipt(ALI, "支付宝", "退款成功后将通知您，退款金额18元", false);
        receipt(WX, "微信支付", "退款处理中，预计3元原路退回", false);
        receipt(WX, "微信支付", "退款到账通知，原路退回中，退款金额30元", false);
        receipt(WX, "微信支付", "退款到账通知，款项将在3个工作日退回，退款金额30元", false);
        receipt(ALI, "退款成功", "退款失败，退款金额￥6.00", false);
        receipt(ALI, "支付宝", "退款成功后已撤销，退款金额6元", false);
        receipt(ALI, "支付宝", "你已向顾客退款成功40元", false);
        receipt(ALI, "支付宝", "退款成功，已退款给买家10元", false);
        receipt(WX, "微信支付", "转账退回，退款成功，退款金额18元", false);
        receipt(WX, "微信支付", "押金退款成功，退款金额20元", false);
        receipt(ALI, "支付宝", "先用后付退款成功，退款金额5元", false);
        receipt(ALI, "支付宝", "先用后付押金已解冻，原支付金额20元，退款20元已到账支付宝余额", false);
        receipt(WX, "微信支付", "押金退款成功，退款金额20元已到账微信零钱", false);
        receipt(ALI, "张同学", "退款成功20元", false);
        receipt(WX, "微信", "群友：退款成功20元", false);
        receipt(ALI, "支付宝", "退款成功，原订单实付80元，余额180元", true);
        receipt(ALI, "退款到账通知", "原订单金额：￥8.88", true);
        receipt(ALI, "退款到账通知", "余额：￥8.88", true);
        receipt(ALI, "退款到账", "￥8.88\n账户余额20元", true);
        receipt(ALI, "退款成功", "￥8.88\n原支付金额8.88元", true);
        receipt(WX, "微信支付", "退款成功，实退金额：**.**，原支付金额20元", true);
        receipt(ALI, "退款成功", "退款金额8元，实际退款金额12元，实退金额10元", true);
        receipt(ALI, "退款成功", "退款金额8元，优惠券退还2元", true);
        receipt(WX, "微信支付", "退款到账通知，累计退款150元", true);
        receipt(ALI, "支付宝", "退款成功，退款金额0元", true);
        PaymentParser.Payment receipt = PaymentParser.parse(ALI, "支付成功", "实付42元。订单号：A12345678");
        PaymentParser.Payment other = PaymentParser.parse(ALI, "支付成功", "实付42元。订单号：A12345679");
        if (receipt == null || other == null || !receipt.eventKey("A", 1).equals(receipt.eventKey("B", 2))
                || receipt.eventKey("A", 1).equals(other.eventKey("A", 1))) throw new AssertionError("order identity");
        PaymentParser.Payment noOrder = PaymentParser.parse(ALI, "支付成功", "实付42元");
        if (noOrder == null || noOrder.eventKey("A", 1).equals(noOrder.eventKey("A", 2))
                || !noOrder.eventKey("A", 1).equals(noOrder.eventKey("A", 1))) throw new AssertionError("notification identity");
        // Frozen keys from the expense-only version: an upgrade must never rebook these expenses.
        if (!"pQVt2vIZHS0_ox3fVfr6m2y6MF1nUrEULBPRcTZhYhc".equals(receipt.eventKey("A", 1))
                || !"WiopNZGfvLms5Zs91_Em4v8K-wv7WD-0v5h11Yjunx8".equals(noOrder.eventKey("A", 1))) {
            throw new AssertionError("legacy expense key changed");
        }
        String original = "退款成功 42元\n原订单号：A12345678";
        PaymentParser.Payment first = refund(ALI, "支付宝", original + "\n退款单号：A12345678", 4200);
        PaymentParser.Payment next = refund(ALI, "支付宝", original + "\n退款单号：A12345679", 4200);
        PaymentParser.Payment withoutRefundId = refund(ALI, "支付宝", original, 4200);
        if (!first.eventKey("A", 1).equals(first.eventKey("B", 2))
                || first.eventKey("A", 1).equals(next.eventKey("A", 1))
                || first.eventKey("A", 1).equals(receipt.eventKey("A", 1))) throw new AssertionError("refund ID namespace");
        if (withoutRefundId.eventKey("A", 1).equals(withoutRefundId.eventKey("A", 2))
                || withoutRefundId.eventKey("A", 1).equals(noOrder.eventKey("A", 1))) throw new AssertionError("partial refund identity");
        System.out.println(count + " expenses, " + refundCount + " refunds, " + diagnosticCount
                + " receipt diagnostics and 5 event identity checks passed.");
    }
}
