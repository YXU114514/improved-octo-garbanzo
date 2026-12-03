package cn.suibi.ledger;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses wallet receipts for completed personal expenses and refunds. */
final class PaymentParser {
    static final String WECHAT = "com.tencent.mm";
    static final String ALIPAY = "com.eg.android.AlipayGphone";

    private static final String REFUND_TITLE = "退款(?:成功|到账(?:通知|提醒)?|通知|凭证)";
    private static final String ALIPAY_MESSAGE = "(?:支付宝)?支付(?:助手|消息)";
    private static final Pattern ALIPAY_MESSAGE_TITLE = Pattern.compile(ALIPAY_MESSAGE);
    private static final Pattern ALIPAY_BODY_HEADER = Pattern.compile("^(?:" + ALIPAY_MESSAGE + "|支付宝)[ \\t]*(?::|\\n)\\s*");
    private static final Pattern WECHAT_TITLE = Pattern.compile("微信支付(?:凭证|通知|成功|" + REFUND_TITLE + ")?|支付凭证");
    private static final Pattern ALIPAY_TITLE = Pattern.compile(
            "支付宝(?:支付(?:通知|成功)|交易(?:提醒|通知)|消费提醒|通知|" + REFUND_TITLE + ")?|"
            + REFUND_TITLE + "|(?:支付|付款|消费|扣款|交易)(?:成功|凭证|通知|提醒)");
    private static final Pattern WECHAT_SIGNED = Pattern.compile(
            "^(?:\\[微信支付\\]|【微信支付】|微信支付(?:凭证|通知)?\\s*[:：])\\s*(.+)$", Pattern.DOTALL);
    private static final Pattern WECHAT_RECEIPT_HEADER = Pattern.compile("^微信支付(?:凭证|" + REFUND_TITLE + ")(?:[\\s:]|$)");
    private static final Pattern INLINE_TITLE = Pattern.compile(
            "^(微信支付(?:凭证|通知|" + REFUND_TITLE + ")?|" + ALIPAY_MESSAGE + "|支付宝|" + REFUND_TITLE
            + "|(?:支付|付款|消费|扣款)(?:成功|凭证|通知))\\s*[:：]\\s*(.+)$");
    private static final Pattern ALIPAY_RECEIPT_TITLE = Pattern.compile(
            "^(?:(?:(?:支付|付款|消费|扣款|退款)成功|退款(?:已)?到账)(?:$|[ :，,。.¥0-9])|(?:你|您)已(?:向|在|成功|支付|消费|付款|收到退款))");
    private static final Pattern LEADING_FIELD = Pattern.compile("^([^\\s:,。]{1,32})\\s*:");
    private static final Pattern RECEIPT_LABEL = Pattern.compile(
            "(?:微信支付|支付宝)?(?:支付|交易|付款|消费|扣款|收款方|商户|商家|商品|订单|服务|实付|实际|优惠|原价|"
            + "金额|余额|本次|退款|实退|原支付|原订单|原交易|账单|温馨提示|提醒|通知|微信支付|支付宝)[\\u3400-\\u9fff]{0,8}");
    private static final Pattern GROUP_HEADER = Pattern.compile(
            "^(?:\\[\\s*[0-9]+\\s*条[^\\]]*\\]|【\\s*[0-9]+\\s*条[^】]*】|群聊[:：])");
    private static final String FOREIGN_CURRENCY = "美元|港元|港币|日元|欧元|英镑|美金|USD|HKD|JPY|EUR|GBP";
    private static final Pattern NOT_EXPENSE = Pattern.compile(
            "退款|退回|退还|退费|收款(?:成功|提醒|通知|金额|码)|收入金额|顾客付款|成功收款|已收款|收钱(?:成功|提醒)|收到.{0,12}(?:款|转账)|"
            + "(?:向|给)(?:你|您)(?:已)?(?:成功)?(?:付款|支付|转入)|到账|入账|转账|红包|充值|提现|"
            + "还款|借款|还贷|(?:支付|付款|扣款|交易)(?:失败|取消|关闭|中)|(?:未|待|等待|取消|请|即将)(?:支付|付款|扣款)|"
            + "未成功|未完成|待确认|付款请求|请确认|预授权|验证码|预扣|将于|" + FOREIGN_CURRENCY);
    private static final Pattern NON_FINAL_AMOUNT = Pattern.compile("优惠|立减|原价|原金额|抵扣|折扣|待付|应付|待扣|预计|预估");
    private static final Pattern COMPLETED = Pattern.compile(
            "(?:支付|付款|消费|扣款)(?:成功|凭证)|已(?:成功)?(?:支付|付款|消费|支出|扣款)|成功(?:支付|付款|消费|扣款)|"
            + "(?:你|您)已(?:向|在)[^\\n]{1,64}?(?:付款|支付|消费)|(?:你|您)(?:向|在)[^\\n]{1,64}?(?:支付了|付款了|消费了)");
    private static final String NUMBER = "(?:[1-9][0-9]{0,2}(?:,[0-9]{3})+|0|[1-9][0-9]{0,7})(?:\\.[0-9]{1,2})?";
    private static final String MONEY = "(?:(?<![+\\-])(?:¥|人民币)\\s*" + NUMBER
            + "(?![0-9]|[.,][0-9])(?:\\s*元)?|(?<![0-9+¥\\-])(?<![0-9][.,])" + NUMBER + "\\s*元)";
    private static final Pattern ANY_MONEY = Pattern.compile(MONEY);
    private static final String DETAIL_LINK = "(?:点击|点此)?查看(?:本笔)?(?:账单|交易|支付)?详情";
    private static final String MERCHANT_DETAIL = "(?:(?:商户(?:名称)?|商家(?:名称)?|商户名|收款方|交易对象|商品(?:说明)?)"
            + "[ \\t]*:[ \\t]*)?[\\p{L}\\p{N}·&()_' \\t-]{1,64}";
    // A service-like name alone is insufficient. Match an entire single-payment sentence,
    // with at most one short description and a link to that payment's details.
    private static final Pattern ALIPAY_PERSONAL_DEBIT = Pattern.compile(
            "^(?:你|您)(?:有一笔\\s*(?:" + MONEY + "\\s*的?支出|支出\\s*[:,]?\\s*(?:金额\\s*[:为]?\\s*)?" + MONEY + ")"
            + "|已(?:经)?(?:(?:向|在)[^\\n,:。!?！？]{1,64}?)?(?:成功)?(?:支付|付款|消费|扣款)(?:了)?\\s*" + MONEY + ")"
            + "(?:\\s*(?:[,。.!]|\\n)\\s*(?:" + DETAIL_LINK + "|" + MERCHANT_DETAIL
            + "(?:\\s*[,。]\\s*" + DETAIL_LINK + ")?))?\\s*[。.!]?\\s*$");
    private static final Pattern ALIPAY_NON_TRANSACTION = Pattern.compile(
            "预约|设置|开通|签约|计划|预算|尚未|预计|将要|待付|待扣|待确认|待处理|未完成|取消|撤销|失败|余额不足|"
            + "领取|领券|返现|优惠|奖励|活动|示例|如果|收入|汇总|合计|累计|多笔|另有|另外|"
            + "(?:共|等)[^，,。\\n]{0,8}笔|(?:[0-9]+|[二两三四五六七八九十]+)笔");
    private static final Pattern ALIPAY_OUTLAY_START = Pattern.compile("^[你您]有一笔");
    // Only a personal outlay declared by Alipay's transaction-alert channel is authoritative by itself.
    private static final Pattern ALIPAY_DEBIT_HEAD = Pattern.compile(
            "^([你您]有一笔[ \\t]*(" + MONEY + ")[ \\t]*的支出)(?=$|[ \\t]*(?:[,。!;\\n]|\\.(?![0-9])))");
    private static final Pattern MULTIPLE_DEBITS = Pattern.compile(
            "[你您]有一笔[^,。;\\n]{0,48}(?:的支出|的收入|已到账)|(?:另有|另(?:外)?一笔|又一笔|还有一笔)"
            + "[^,。;\\n]{0,24}(?:付款|支付|扣款|支出|收入|收款|转账)|"
            + "(?:等|共计?|合计)\\s*(?:[2-9]|[1-9][0-9]+|[二两三四五六七八九十]+)\\s*(?:笔|条交易提醒)|多笔(?:交易|支付|支出)?汇总");
    private static final Pattern CONFLICTING_TRANSACTION = Pattern.compile(
            "(?:付款|支付|扣款|消费|收款|转账)(?:成功|完成|了)\\s*[:,]?\\s*" + MONEY
            + "|已(?:成功)?(?:付款|支付|扣款|消费|收款|转账)\\s*[:,]?\\s*" + MONEY
            + "|(?:交易|订单|付款|支付|支出|扣款)(?:现已|已被|已|最终)?(?:失败|撤销|取消|关闭|未完成|未成功|待支付|待确认)"
            + "|(?:交易|付款|扣款)预计[^,。;\\n]{0,12}完成|已(?:撤销|作废|取消|退款)|退款(?:已)?(?:完成|成功|到账)"
            + "|已原路(?:退回|退还)|(?:原款|款项|这笔钱)已(?:退回|退还)"
            + "|(?:本笔|这笔|该笔|本次)(?:交易|付款|支出)?(?:尚未|并未|未)(?:发生|完成|成功|付款|支付|扣款)");
    private static final Pattern CONDITIONAL_EXAMPLE = Pattern.compile(
            "^(?:例(?:如|[:子])|举例|示例|比如|假设|如果|如遇|若|一旦)|(?:规则|示例)\\s*:");
    private static final Pattern CONDITION_FOLLOWS = Pattern.compile("^(?:后|时|的情况下)");
    private static final String NET_LABEL = "(?:实际(?:支付|付款|扣款)|实付)(?:金额)?";
    private static final Pattern NET_LABEL_PRESENT = Pattern.compile(NET_LABEL);
    private static final Pattern NET_PAID = Pattern.compile(
            NET_LABEL + "\\s*[:为]?\\s*(" + MONEY + ")");
    private static final Pattern PAYMENT_AMOUNT = Pattern.compile(
            "(?:(?:付款|支付|消费|扣款|支出)(?:成功|金额|了)?|交易金额)\\s*[:,为]?\\s*(" + MONEY + ")");
    private static final Pattern REVERSE = Pattern.compile("(" + MONEY + ")\\s*[:,]?\\s*(?:支付|付款|消费|扣款)成功");
    private static final Pattern AMOUNT_FIELD = Pattern.compile("(?m)^\\s*金额\\s*:\\s*(" + MONEY + ")\\s*[.。]?\\s*$");
    private static final Pattern RECEIPT_FIELD = Pattern.compile(
            "(?m)^(?:\\s*(?:微信支付(?:凭证)?|支付宝|支付凭证)\\s*[:：]\\s*)?\\s*"
            + "(?:(?:付款|支付|交易|消费|扣款)金额|实付(?:金额)?|实际(?:付款|支付|扣款)(?:金额)?)"
            + "(?:\\s*[:：]|\\s+(?=\\S)|(?=[¥0-9]))");
    private static final Pattern RECEIPT_LINE = Pattern.compile(
            "(?m)^\\s*(?:(?:付款|消费|扣款)\\s*|(?:你|您)向[^\\n]{1,64}?(?:支付|付款)\\s*)"
            + MONEY + "\\s*(?:[.。!！]|[,。]\\s*(?:商户|商家|收款方|付款方式|支付方式|交易时间)[:：][^\\n]+)?\\s*$");
    private static final Pattern AMOUNT_LINE = Pattern.compile("(?m)^\\s*(" + MONEY + ")[.。!！]?\\s*$");
    private static final Pattern BARE_NET = Pattern.compile(
            "(?m)^\\s*" + NET_LABEL + "\\s*:\\s*((?:0|[1-9][0-9]{0,7})\\.[0-9]{2})[.。]?\\s*$");
    private static final Pattern ORDER = Pattern.compile(
            "(?:商户订单号|交易单号|支付宝交易号|微信支付订单号|订单号)\\s*[:：]\\s*([a-zA-Z0-9_-]{8,64})(?![a-zA-Z0-9_-])");

    private static final Pattern REFUND_MENTION = Pattern.compile("退款|实退|退回|退还");
    private static final Pattern NOT_PERSONAL_REFUND = Pattern.compile(
            "退款申请(?:已)?(?:提交|成功|通过)|同意(?:了)?(?:你|您)?(?:的)?退款|受理|预计|预估|处理中|审核|待退|待到账|待入账|"
            + "待处理|待确认|未到账|尚未|未成功|未完成|并非退款成功|不是退款成功|"
            + "(?:并未|没有|未)(?:实际)?(?:到账|入账|退回|退款|成功)|(?:若|如果|一旦)退款|"
            + "退款(?:完成|成功|到账)后[^\\n。]{0,15}(?:将|会|才|可|方)|"
            + "失败|撤销|取消|关闭|正在|发起|办理中|进行中|退回中|退还中|退款中|原路退回中|"
            + "将于|将在|将退|将原路|个工作日|即将|"
            + "转账|红包|解冻|释放额度|恢复额度|免扣|免押|未扣款|未支付|充值|提现|理财|借款|还贷|信用卡还款|"
            + "收款码|顾客付款|商家服务|商家助手|退款支出|收款订单|商户后台|"
            + "(?:你|您)(?:已)?(?:向|给|为)[^\\n,。]{1,40}(?:退款|退还)|"
            + "退款给(?!您|你)|(?:向|给|至)(?:买家|顾客|客户|消费者)|(?:买家|顾客|客户)(?:已(?:收到|收取)|付款)|"
            + FOREIGN_CURRENCY);
    private static final Pattern REFUND_FINAL = Pattern.compile(
            "退款(?:已)?(?:成功|到账|入账|完成)|(?:已成功|成功|已收到(?:商家)?|已获|已)退款|"
            + "(?:你|您)已收到[^\\n,。]{0,35}退款|退款(?:已)?(?:原路)?(?:退回|退还)(?:至|到|你|您)|"
            + "已(?:原路)?(?:退回|退还)(?:至|到|你|您|[\\s。,.!]|$)|"
            + "退款(?:金额)?\\s*[:为]?\\s*" + MONEY + "\\s*已(?:经|成功)?(?:到账|入账)");
    private static final Pattern PURCHASE_REFUND = Pattern.compile("退款|实退|原支付|原订单|消费");
    private static final Pattern DEPOSIT_OR_HOLD = Pattern.compile("押金|保证金|先用后付|预授权");
    private static final Pattern ORIGINAL_PAID = Pattern.compile(
            "(?:原(?:已)?(?:支付|实付|付款)|(?:押金|保证金)已(?:支付|扣款))(?:金额)?\\s*[:为]?\\s*(" + MONEY + ")");
    private static final Pattern CASH_CREDIT = Pattern.compile(
            "已(?:经|成功)?(?:到账|入账|(?:原路)?(?:退回|退还)(?:到|至))\\s*[:至到]?\\s*(?:您的|你的)?"
            + "(?:(?:微信|支付宝)\\s*)?(?:零钱|余额|银行卡|储蓄卡|借记卡|信用卡|支付账户)");
    private static final String REFUND_NET_LABEL = "(?:(?:实退|实际(?:退款|退回|退还|到账))(?:金额)?|退款到账金额)";
    private static final Pattern NET_REFUND = Pattern.compile(
            REFUND_NET_LABEL + "\\s*[:为]?\\s*(" + MONEY + ")");
    private static final Pattern REFUND_NET_FIELD = Pattern.compile("实退|实际(?:退款|退回|退还|到账)|退款到账金额");
    private static final Pattern BARE_REFUND = Pattern.compile(
            "(?m)^\\s*" + REFUND_NET_LABEL + "\\s*:\\s*((?:0|[1-9][0-9]{0,7})\\.[0-9]{2})[.。]?\\s*$");
    private static final Pattern REFUND_AMOUNT = Pattern.compile(
            "(?:本次退款|退款(?:已)?(?:成功|到账|完成)?|(?:已)?(?:原路)?退回|已退还)"
            + "(?:金额\\s*[:为]?\\s*|[ \\t]*[:,为]?[ \\t]*)(" + MONEY + ")");
    private static final Pattern REVERSED_REFUND_AMOUNT = Pattern.compile(
            "(" + MONEY + ")[ \\t]*(?:的退款(?:已)?到账|(?:已)?(?:原路)?(?:退回|退还)(?:至|到)|(?:已)?退款(?:成功|到账))");
    private static final Pattern SIMPLE_REFUND = Pattern.compile(
            "^(?:(?:微信支付|支付宝)\\s*)?(?:(?:微信支付|支付宝)?退款(?:已)?(?:成功|到账|完成)(?:通知|提醒)?)"
            + "\\s*[:,]?\\s*(" + MONEY + ")[。.!]?$");
    private static final Pattern REFUND_DEDUCTIONS = Pattern.compile("优惠|抵扣|折扣|立减|积分|代金券|历史退款|累计退款");
    private static final Pattern REFUND_ORDER = Pattern.compile(
            "(?:退款单号|退款订单号|退款流水号|退款交易号)\\s*:\\s*([a-zA-Z0-9_-]{8,64})(?![a-zA-Z0-9_-])");

    static final class Payment {
        final String source;
        final long cents;
        final String order;
        final boolean refund;

        Payment(String source, long cents, String order, boolean refund) {
            this.source = source;
            this.cents = cents;
            this.order = order;
            this.refund = refund;
        }

        String eventKey(String notificationKey, long eventTime) {
            // IDs used by a messaging app can be reused across payments, so include event time.
            String identity = order.isEmpty() ? notificationKey + "|" + eventTime + "|" + cents : "order|" + order;
            if (refund) identity = "refund|" + identity;
            return digest(source + "|" + identity);
        }
    }

    static String digest(String identity) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static boolean isServiceTitle(String packageName, String rawTitle) {
        String title = clean(rawTitle);
        return (WECHAT.equals(packageName) && WECHAT_TITLE.matcher(title).matches())
                || (ALIPAY.equals(packageName)
                && (ALIPAY_TITLE.matcher(title).matches() || ALIPAY_MESSAGE_TITLE.matcher(title).matches()));
    }

    static boolean looksLikeReceipt(String packageName, String title, String body) {
        return receiptText(packageName, title, body) != null;
    }

    /** Used by notification readers when framework summary metadata disagrees with visible content. */
    static boolean isAlipaySingleDebit(String title, String body) {
        String text = receiptText(ALIPAY, title, body);
        if (text == null) return false;
        String sentence = text.substring(text.indexOf('\n') + 1);
        return alipayDebitSentence(sentence) && uniqueAmount(ANY_MONEY.matcher(sentence), 0) > 0;
    }

    private static boolean alipayDebitSentence(String text) {
        if (!ALIPAY_PERSONAL_DEBIT.matcher(text).matches() || ALIPAY_NON_TRANSACTION.matcher(text).find()
                || NOT_EXPENSE.matcher(text).find() || REFUND_MENTION.matcher(text).find()
                || NON_FINAL_AMOUNT.matcher(text).find() || NET_LABEL_PRESENT.matcher(text).find()) return false;
        Matcher amounts = ANY_MONEY.matcher(text);
        return amounts.find() && !amounts.find();
    }

    /** Extract the asserted debit, without using money or numbers from the explanatory text. */
    static String alipayDebitHeadline(String rawTitle, String rawBody) {
        String title = clean(rawTitle);
        if (!"交易提醒".equals(title) && !"支付宝交易提醒".equals(title)) return "";
        String body = clean(rawBody);
        Matcher head = ALIPAY_DEBIT_HEAD.matcher(body);
        if (!head.find() || uniqueAmount(ANY_MONEY.matcher(head.group(1)), 0) <= 0) return "";
        String remainder = body.substring(head.end());
        for (String clause : remainder.split("[。!;\\n]|(?<![0-9]),|,(?![0-9])")) {
            String line = clause.trim();
            if (CONDITIONAL_EXAMPLE.matcher(line).find()) continue;
            if (MULTIPLE_DEBITS.matcher(line).find()) return "";
            Matcher correction = CONFLICTING_TRANSACTION.matcher(line);
            while (correction.find()) {
                if (!CONDITION_FOLLOWS.matcher(line.substring(correction.end())).find()) return "";
            }
        }
        return head.group(1).replaceAll("\\s+", "");
    }

    private static String receiptText(String packageName, String rawTitle, String rawBody) {
        if (!WECHAT.equals(packageName) && !ALIPAY.equals(packageName)) return null;
        if ((rawTitle != null && rawTitle.length() > 4096) || (rawBody != null && rawBody.length() > 4096)) return null;
        String title = clean(rawTitle);
        String body = clean(rawBody);
        boolean wechat = WECHAT.equals(packageName);
        Matcher inline = INLINE_TITLE.matcher(title);
        if (inline.matches()) {
            body = inline.group(2) + (body.isEmpty() ? "" : "\n" + body);
            title = inline.group(1);
        } else if (!wechat) {
            String combined = title + (body.isEmpty() ? "" : "\n" + body);
            if (ALIPAY_RECEIPT_TITLE.matcher(title).find() || alipayDebitSentence(combined)) {
                body = combined;
                title = "支付宝";
            }
        }
        // WeChat also carries ordinary conversations. Accept only payment-service shaped messages.
        if (wechat && "微信".equals(title) && WECHAT_RECEIPT_HEADER.matcher(body).find()) {
            title = "微信支付";
        } else if (wechat && "微信".equals(title)) {
            Matcher signed = WECHAT_SIGNED.matcher(body);
            if (!signed.matches()) return null;
            title = "微信支付";
            body = signed.group(1).trim();
        }
        if (!isServiceTitle(packageName, title)) return null;
        boolean personalDebit = false;
        if (!wechat) {
            Matcher header = ALIPAY_BODY_HEADER.matcher(body);
            // An explicit transaction reminder supplies its amount in the opening statement.
            String sentence = header.find() ? body.substring(header.end()) : body;
            if (("交易提醒".equals(title) || "支付宝交易提醒".equals(title)) && ALIPAY_DEBIT_HEAD.matcher(sentence).find()) {
                String headline = alipayDebitHeadline(title, sentence);
                return headline.isEmpty() ? null : title + "\n" + headline;
            }
            personalDebit = alipayDebitSentence(sentence);
            if (!personalDebit && (ALIPAY_MESSAGE_TITLE.matcher(title).matches()
                    || ALIPAY_OUTLAY_START.matcher(sentence).find())) return null;
            if (personalDebit) body = sentence;
        }
        Matcher leading = LEADING_FIELD.matcher(body);
        if (GROUP_HEADER.matcher(body).find()
                || (!personalDebit && leading.find() && !RECEIPT_LABEL.matcher(leading.group(1)).matches())) return null;
        String text = title + "\n" + body;
        if (REFUND_MENTION.matcher(text).find()) {
            if (NOT_PERSONAL_REFUND.matcher(text).find() || !PURCHASE_REFUND.matcher(text).find()) return null;
            // A deposit release need not move cash. Require both the original charge and an actual wallet/bank credit.
            if (DEPOSIT_OR_HOLD.matcher(text).find()
                    && (uniqueAmount(ORIGINAL_PAID.matcher(text), 1) <= 0 || !CASH_CREDIT.matcher(text).find())) return null;
            return REFUND_FINAL.matcher(text).find() ? text : null;
        }
        if (NOT_EXPENSE.matcher(text).find()) return null;
        return personalDebit || COMPLETED.matcher(text).find() || RECEIPT_FIELD.matcher(body).find() || RECEIPT_LINE.matcher(body).find()
                ? text : null;
    }

    static Payment parse(String packageName, String rawTitle, String rawBody) {
        String text = receiptText(packageName, rawTitle, rawBody);
        if (text == null) return null;
        String source = WECHAT.equals(packageName) ? "微信支付" : "支付宝";
        if (REFUND_MENTION.matcher(text).find()) {
            long amount = refundAmount(text);
            if (amount <= 0) return null;
            // One purchase can have multiple partial refunds. Only a refund-specific ID is stable here.
            Matcher order = REFUND_ORDER.matcher(text);
            return new Payment(source, amount, order.find() ? order.group(1) : "", true);
        }

        // Prefer the explicit amount actually paid if a receipt also lists discounts or original price.
        long amount;
        if (NET_LABEL_PRESENT.matcher(text).find()) {
            amount = uniqueAmount(NET_PAID.matcher(text), 1);
            long bare = uniqueAmount(BARE_NET.matcher(text), 1);
            if (bare < 0 || (bare > 0 && amount != 0 && amount != bare)) return null;
            if (amount == 0) amount = bare;
        } else {
            if (NON_FINAL_AMOUNT.matcher(text).find()) return null;
            amount = uniqueAmount(PAYMENT_AMOUNT.matcher(text), 1);
            if (amount == 0) amount = uniqueAmount(REVERSE.matcher(text), 1);
            if (amount == 0 && COMPLETED.matcher(text).find()) amount = uniqueAmount(AMOUNT_FIELD.matcher(text), 1);
            if (amount == 0) amount = uniqueAmount(AMOUNT_LINE.matcher(text), 1);
            if (amount == 0 && ALIPAY.equals(packageName)) {
                String body = text.substring(text.indexOf('\n') + 1);
                if (alipayDebitSentence(body)) amount = uniqueAmount(ANY_MONEY.matcher(body), 0);
            }
            // The receipt mentions more than one amount without identifying the final amount paid.
            if (amount != uniqueAmount(ANY_MONEY.matcher(text), 0)) return null;
        }
        if (amount <= 0) return null;
        Matcher order = ORDER.matcher(text);
        return new Payment(source, amount, order.find() ? order.group(1) : "", false);
    }

    private static long refundAmount(String text) {
        long actual = uniqueAmount(NET_REFUND.matcher(text), 1);
        long bare = uniqueAmount(BARE_REFUND.matcher(text), 1);
        if (bare < 0 || (bare > 0 && actual != 0 && actual != bare)) return -1;
        if (actual != 0) return actual;
        if (bare != 0) return bare;
        if (REFUND_NET_FIELD.matcher(text).find() || REFUND_DEDUCTIONS.matcher(text).find()) return -1;
        long labeled = uniqueAmount(REFUND_AMOUNT.matcher(text), 1);
        long reversed = uniqueAmount(REVERSED_REFUND_AMOUNT.matcher(text), 1);
        if (labeled < 0 || (reversed != 0 && labeled != 0 && reversed != labeled)) return -1;
        if (labeled != 0) return labeled;
        if (reversed != 0) return reversed;
        // Only a completed-refund heading and the standalone amount, with no balance or order details.
        return uniqueAmount(SIMPLE_REFUND.matcher(text), 1);
    }

    private static long uniqueAmount(Matcher matcher, int group) {
        long cents = 0;
        while (matcher.find()) {
            String raw = matcher.group(group).replaceAll("[¥元人民币,\\s]", "");
            BigDecimal number = new BigDecimal(raw);
            if (number.signum() <= 0 || number.compareTo(new BigDecimal("99999999.99")) > 0) return -1;
            long next = number.movePointRight(2).longValueExact();
            if (cents != 0 && cents != next) return -1;
            cents = next;
        }
        return cents;
    }

    private static String clean(String text) {
        if (text == null || text.length() > 4096) return "";
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\\u200B-\\u200F\\uFEFF]", "").trim();
    }
}
