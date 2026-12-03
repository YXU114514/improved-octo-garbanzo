package cn.suibi.ledger;

import android.app.Notification;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A transient snapshot of a single wallet notification for the payment parser. */
final class ReceiptNotification {
    final String title;
    final String body;
    final long eventTime;
    final String skipReason;

    private static final String GROUP = "系统标记为汇总，无法确认单笔交易";
    private static final String GROUP_CHAT = "系统标记为群聊，无法确认单一支付服务发送者";
    private static final String MULTIPLE = "通知包含多条消息或交易，已跳过";
    private static final String CHAT = "会话来源无法确认为支付服务";
    private static final String AMBIGUOUS = "通知可能包含多笔交易，已跳过";
    private static final String UNREADABLE = "通知内容为空或格式无法读取";
    private static final int MAX_TEXT = 4096;
    private static final Pattern UNREAD_COUNT = Pattern.compile(
            "(?:^|[\\[【(（])\\s*(?:[2-9]|[1-9][0-9]+)\\+?\\s*条(?:新)?(?:消息|通知)?\\s*(?:[\\]】)）]|$)"
                    + "|(?:收到|共有|共收到)\\s*(?:[2-9]|[1-9][0-9]+)\\+?\\s*条(?:新)?(?:消息|通知)");
    private static final Pattern INBOX_DETAIL = Pattern.compile(
            "^(支付金额|付款金额|消费金额|实付金额|实付|交易金额|优惠金额|优惠|商家名称|商户名称|商家|商户"
                    + "|收款方|订单金额|实际支付金额|实际付款金额|商品说明|商品名称"
                    + "|支付方式|付款方式|支付时间|付款时间|交易时间|商户订单号|支付宝交易号|交易单号|订单号"
                    + "|退款金额|本次退款金额|实际退款金额|实退金额|退款状态|退款时间|退款去向|退款方式|到账时间"
                    + "|退款单号|商户退款单号|退款订单号|原订单号|原支付金额|原订单金额)\\s*[:：].+$");
    private static final Pattern AMOUNT_ONLY = Pattern.compile(
            "(?:[¥￥]\\s*[0-9][0-9,.]*|(?:人民币\\s*)?[0-9][0-9,.]*\\s*元)");
    private static final Pattern NEUTRAL = Pattern.compile(
            "新消息|消息通知|通知|(?:您|你)?(?:已)?收到(?:了)?一条(?:新)?(?:消息|通知)"
                    + "|(?:通知详情[:：]\\s*)?点击(?:打开)?查看(?:详情)?|通知内容已隐藏");
    private static final Pattern TICKER_PREFIX = Pattern.compile("^([^:：\\n]{1,24})[:：]\\s*(.+)$", Pattern.DOTALL);
    private static final Pattern TRADE_HEADER = Pattern.compile(
            "^(?:[【\\[](?:支付宝)?交易提醒[】\\]]|(?:支付宝)?交易提醒(?=$|[\\s,，:：]))[\\s,，:：]*");
    private static final Pattern MANY = Pattern.compile(
            "(?:[2-9]|[1-9][0-9]+|[两二三四五六七八九十百]+)\\s*\\+?\\s*(?:条(?:未读|新)?(?:消息|通知)|笔(?:交易|付款|消费|支出|账单)?)");
    private static final Pattern SUMMARY_LABEL = Pattern.compile(
            "(?:支付宝)?消息中心|支付消息|交易消息|(?:共|来自支付宝的)?\\s*(?:1|一)\\s*条(?:未读|新)?(?:消息|通知)");
    private static final Pattern PARTY = Pattern.compile(
            "(?:^|[,;。!\\n])\\s*(?:商户(?:名称|名)?|商家(?:名称)?|收款方|交易对象)\\s*:\\s*([^,;。!\\n]{1,100})");
    private static final Pattern TRADE_ID = Pattern.compile(
            "(?:^|[,;。!\\n])\\s*(?:商户订单号|订单号|交易单号|支付宝交易号)\\s*:\\s*([a-zA-Z0-9_-]{8,64})");
    private static final Pattern BARE_PARTY = Pattern.compile(
            "^,\\s*([A-Za-z][A-Za-z0-9 &._'-]{0,40}|[\\p{L}\\p{N}·（）() -]{1,40}(?:商户|公司|商场|超市|食堂|商行|餐厅|便利店|门店|分店|店))"
                    + "(?=[,;。!\\n]|$)");

    private ReceiptNotification(String title, String body, long eventTime, String skipReason) {
        this.title = title;
        this.body = body;
        this.eventTime = eventTime;
        this.skipReason = skipReason;
    }

    private static ReceiptNotification skip(long time, String reason) {
        return new ReceiptNotification("", "", time, reason);
    }

    static ReceiptNotification read(String pkg, Notification n, long postTime) {
        if (!PaymentParser.WECHAT.equals(pkg) && !PaymentParser.ALIPAY.equals(pkg)) {
            return skip(postTime, "非微信或支付宝通知");
        }
        if (n == null) return skip(postTime, UNREADABLE);
        long time = n.when > 0 ? n.when : postTime;
        try {
            Bundle extras = n.extras == null ? Bundle.EMPTY : n.extras;
            boolean alipay = PaymentParser.ALIPAY.equals(pkg);
            boolean chat = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION);
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || chat) {
                if (alipay) return readAlipaySummary(n, extras, time, chat);
                return skip(time, chat ? GROUP_CHAT : GROUP);
            }
            String compactTitle = field(extras, Notification.EXTRA_TITLE);
            String bigTitle = field(extras, Notification.EXTRA_TITLE_BIG);
            if (UNREAD_COUNT.matcher(compactTitle).find() || UNREAD_COUNT.matcher(bigTitle).find()) {
                return skip(time, MULTIPLE);
            }
            if (alipay && NEUTRAL.matcher(compactTitle).matches()) compactTitle = "";
            if (alipay && NEUTRAL.matcher(bigTitle).matches()) bigTitle = "";
            boolean useBigTitle = !bigTitle.isEmpty() && (compactTitle.isEmpty()
                    || ((compactTitle.equals("微信") || compactTitle.equals("支付宝"))
                    && PaymentParser.isServiceTitle(pkg, bigTitle)));
            String title = useBigTitle ? bigTitle : compactTitle;
            if (extras.containsKey(Notification.EXTRA_MESSAGES)) {
                return latestMessage(pkg, extras, title, time);
            }
            if (extras.containsKey(Notification.EXTRA_HISTORIC_MESSAGES)) return skip(time, CHAT);
            String conversation = field(extras, Notification.EXTRA_CONVERSATION_TITLE);
            if (!conversation.isEmpty() && !PaymentParser.isServiceTitle(pkg, conversation)) return skip(time, CHAT);

            String compact = field(extras, Notification.EXTRA_TEXT);
            String expanded = field(extras, Notification.EXTRA_BIG_TEXT);
            if (alipay && NEUTRAL.matcher(compact).matches()) compact = "";
            if (alipay && NEUTRAL.matcher(expanded).matches()) expanded = "";
            // An expanded contact name is stronger evidence of a chat than the app label is of a receipt.
            if (alipay && (compactTitle.isEmpty() || compactTitle.equals("支付宝")) && !bigTitle.isEmpty()
                    && !PaymentParser.isServiceTitle(pkg, bigTitle)
                    && !PaymentParser.looksLikeReceipt(pkg, bigTitle, expanded)) return skip(time, CHAT);
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            String details = "";
            if (lines != null && lines.length > 0) {
                details = inboxBody(pkg, title, lines);
                if (details == null) return skip(time, AMBIGUOUS);
            }
            if (alipay && differentViews(title, compact, expanded, details)) return skip(time, AMBIGUOUS);
            String body = merge(expanded, details);
            body = alipay ? mergeAlipayViews(title, compact, body) : merge(compact, body);
            if (body == null) return skip(time, AMBIGUOUS);
            if (UNREAD_COUNT.matcher(body).find()) return skip(time, MULTIPLE);
            // BigContentTitle can carry the completion status while the body contains only the amount.
            if (!useBigTitle && !bigTitle.equals(title)) body = merge(bigTitle, body);
            if (alipay && n.tickerText != null) {
                ReceiptNotification ticker = alipayTicker(title, text(n.tickerText), time,
                        Notification.CATEGORY_MESSAGE.equals(n.category));
                if (ticker != null) {
                    if (different(PaymentParser.parse(pkg, title, body), PaymentParser.parse(pkg, ticker.title, ticker.body))) {
                        return skip(time, AMBIGUOUS);
                    }
                    if (body.isEmpty()) return ticker;
                }
            }
            if (title.isEmpty() && body.isEmpty()) return skip(time, UNREADABLE);
            if (body.length() > MAX_TEXT) return skip(time, UNREADABLE);
            if (alipay && (TRADE_HEADER.matcher(title).find() || TRADE_HEADER.matcher(body).find())) {
                String debit = debitBody(title, body);
                if (!debit.isEmpty()) return new ReceiptNotification("交易提醒", debit, time, null);
            }
            return new ReceiptNotification(title, body, time, null);
        } catch (RuntimeException malformed) {
            // Some vendor notifications use unexpected Bundle value types.
            return skip(time, UNREADABLE);
        }
    }

    /** Pairing also requires identical event time, group and opposite roles. Presentation copy is irrelevant. */
    static String alipayDebitText(String title, String body) {
        if (title == null || body == null) return "";
        String debit = debitBody(title, body);
        if (debit.isEmpty()) return "";
        String normalized = Normalizer.normalize(debit, Normalizer.Form.NFKC);
        String headline = PaymentParser.alipayDebitHeadline("交易提醒", debit);
        if (headline.isEmpty()) return withoutSpaces(normalized);
        String key = withoutSpaces(headline);
        Matcher merchant = PARTY.matcher(normalized);
        String party = "";
        if (merchant.find()) {
            party = merchant.group(1).trim();
        } else {
            String whole = withoutSpaces(normalized);
            if (whole.startsWith(key)) {
                Matcher bare = BARE_PARTY.matcher(whole.substring(key.length()));
                if (bare.find()) party = bare.group(1);
            }
        }
        if (!party.isEmpty()) key += "," + withoutSpaces(party);
        Matcher order = TRADE_ID.matcher(normalized);
        if (order.find()) key += ",订单号:" + order.group(1);
        return key;
    }

    private static String withoutSpaces(String value) {
        return value.replaceAll("[\\s\\p{Z}\\u200B-\\u200F\\uFEFF]+", "");
    }

    private static String debitBody(String title, String body) {
        String text = body;
        Matcher heading = TRADE_HEADER.matcher(title);
        if (heading.find() && heading.end() < title.length()) {
            text = merge(title.substring(heading.end()), body);
            title = "交易提醒";
        } else if (body.isEmpty() && PaymentParser.isAlipaySingleDebit("支付宝", title)) {
            text = title;
            title = "支付宝";
        }
        if (!PaymentParser.isServiceTitle(PaymentParser.ALIPAY, title)) return "";
        heading = TRADE_HEADER.matcher(text);
        if (heading.find()) {
            text = text.substring(heading.end());
            title = "交易提醒";
        }
        return PaymentParser.isAlipaySingleDebit(title, text) ? text : "";
    }

    private static String mergeAlipayViews(String title, String first, String second) {
        if (!first.isEmpty() && !second.isEmpty() && !first.equals(second)) {
            String a = alipayDebitText(title, first), b = alipayDebitText(title, second);
            if (!a.isEmpty() && !b.isEmpty()) {
                if (a.equals(b)) return first.length() > second.length() ? first : second;
                if (isShortView(a, b)) return second;
                if (isShortView(b, a)) return first;
                return null;
            }
        }
        return merge(first, second);
    }

    private static ReceiptNotification readAlipaySummary(Notification n, Bundle extras, long time, boolean groupChat) {
        // On an ambiguous group envelope the app's declared event count is evidence of more than one item.
        // Leave ordinary child receipts independent of the launcher's numeric badge.
        if (n.number > 1) return skip(time, "此分组通知的事件计数大于一，已跳过");
        String conversation = field(extras, Notification.EXTRA_CONVERSATION_TITLE);
        if (!conversation.isEmpty() && !tradeTitle(conversation)) return skip(time, GROUP_CHAT);
        Parcelable[] history = extras.getParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES);
        if (history != null && history.length > 0) return skip(time, MULTIPLE);
        SingleDebitSummary receipt = new SingleDebitSummary();
        String template = field(extras, Notification.EXTRA_TEMPLATE);
        boolean messaging = extras.containsKey(Notification.EXTRA_MESSAGES)
                || extras.containsKey(Notification.EXTRA_HISTORIC_MESSAGES) || !conversation.isEmpty()
                || (groupChat && Notification.CATEGORY_MESSAGE.equals(n.category)) || template.endsWith("$MessagingStyle")
                || extras.containsKey(Notification.EXTRA_MESSAGING_PERSON)
                || extras.containsKey(Notification.EXTRA_SELF_DISPLAY_NAME)
                || extras.containsKey(Notification.EXTRA_PEOPLE_LIST) || extras.containsKey(Notification.EXTRA_PEOPLE);
        if (messaging) {
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages != null && messages.length > 1) return skip(time, MULTIPLE);
            if (messages == null || messages.length != 1) return skip(time, GROUP_CHAT);
            ReceiptNotification message = decodeMessage(messages[0], time);
            if (message.skipReason != null || !tradeTitle(message.title)) return skip(time, GROUP_CHAT);
            time = message.eventTime;
            receipt.trusted = true;
            if (!receipt.add(message.body) || receipt.body.isEmpty()) return skip(time, GROUP_CHAT);
        } else if ((groupChat || Notification.CATEGORY_MESSAGE.equals(n.category))
                && !tradeTitle(field(extras, Notification.EXTRA_TITLE))
                && !tradeTitle(field(extras, Notification.EXTRA_TITLE_BIG))) {
            // A bare group-conversation flag is sometimes attached to a non-chat notification.
            // In this case a quoted service name in the body cannot establish its origin.
            return skip(time, GROUP_CHAT);
        }
        for (String key : new String[]{Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG, Notification.EXTRA_TEXT,
                Notification.EXTRA_BIG_TEXT}) {
            String value = field(extras, key);
            if (hasMany(value)) return skip(time, MULTIPLE);
            if (!receipt.add(value)) return skip(time, GROUP);
        }
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        boolean sawLine = false;
        if (lines != null) for (CharSequence raw : lines) {
            String line = text(raw);
            if (line.isEmpty()) continue;
            if (!tradeTitle(line)) {
                if (sawLine || hasMany(line)) return skip(time, MULTIPLE);
                sawLine = true;
            }
            if (!receipt.add(line)) return skip(time, GROUP);
        }
        for (String key : new String[]{Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT}) {
            String value = field(extras, key);
            if (hasMany(value)) return skip(time, MULTIPLE);
            if (!SUMMARY_LABEL.matcher(value).matches() && !receipt.add(value)
                    && !receipt.acceptFooter(value)) return skip(time, GROUP);
        }
        String ticker = text(n.tickerText);
        if (hasMany(ticker)) return skip(time, MULTIPLE);
        if (!receipt.add(ticker) || !receipt.trusted || receipt.body.isEmpty()) return skip(time, GROUP);
        return new ReceiptNotification("交易提醒", receipt.body, time, null);
    }

    private static boolean hasMany(String text) {
        if (UNREAD_COUNT.matcher(text).find()) return true;
        if (!MANY.matcher(text).find()) return false;
        // Use the parser's transaction checks for a confirmed first sentence. A reward can count
        // future transactions without describing a second completed payment.
        Matcher header = TRADE_HEADER.matcher(text);
        String body = header.find() ? text.substring(header.end()) : text;
        return PaymentParser.alipayDebitHeadline("交易提醒", body).isEmpty();
    }

    private static boolean tradeTitle(String text) {
        return "交易提醒".equals(text) || "支付宝交易提醒".equals(text);
    }

    /** Copies across collapsed/expanded views may agree. Separate InboxStyle rows may not repeat. */
    private static final class SingleDebitSummary {
        boolean trusted;
        String body = "", fingerprint = "";

        boolean add(String value) {
            if (value.isEmpty() || "支付宝".equals(value) || NEUTRAL.matcher(value).matches()) return true;
            Matcher header = TRADE_HEADER.matcher(value);
            if (header.find()) {
                trusted = true;
                value = value.substring(header.end());
                if (value.isEmpty()) return true;
            }
            if (!(value.startsWith("你有一笔") || value.startsWith("您有一笔"))
                    || hasMany(value)) return false;
            String key = alipayDebitText("交易提醒", value);
            if (key.isEmpty()) return false;
            if (key.equals(fingerprint)) {
                if (value.length() > body.length()) body = value;
                return true;
            }
            if (!fingerprint.isEmpty()) {
                // A short view can omit a comma-delimited merchant detail. Two different details conflict.
                if (isShortView(key, fingerprint)) return true;
                if (!isShortView(fingerprint, key)) return false;
            }
            body = value;
            fingerprint = key;
            return true;
        }

        boolean acceptFooter(String text) {
            if (!trusted || body.isEmpty() || TRADE_HEADER.matcher(text).find()) return false;
            String headline = PaymentParser.alipayDebitHeadline("交易提醒", body);
            if (headline.isEmpty() || PaymentParser.alipayDebitHeadline("交易提醒", body + "\n" + text).isEmpty()) {
                return false;
            }
            // A separately rendered amount, sender, or receipt may contradict the already-verified body.
            PaymentParser.Payment supplemental = PaymentParser.parse(PaymentParser.ALIPAY, "交易提醒", text);
            if (different(PaymentParser.parse(PaymentParser.ALIPAY, "交易提醒", body), supplemental)) return false;
            if (TICKER_PREFIX.matcher(text).matches() && !INBOX_DETAIL.matcher(text).matches()) return false;
            if (INBOX_DETAIL.matcher(text).matches()) return add(headline + "，" + text);
            return true;
        }

    }

    private static boolean isShortView(String shortText, String longText) {
        // NFKC turns a displayed ellipsis into three periods.
        if (shortText.endsWith("...")) return longText.startsWith(shortText.substring(0, shortText.length() - 3));
        return shortText.indexOf(',') < 0 && (shortText.endsWith("支出") || shortText.endsWith("元"))
                && longText.startsWith(shortText + ",");
    }

    private static ReceiptNotification alipayTicker(String title, String ticker, long time, boolean message) {
        String pkg = PaymentParser.ALIPAY;
        if (ticker.isEmpty() || UNREAD_COUNT.matcher(ticker).find()) return null;
        boolean generic = title.isEmpty() || title.equals("支付宝");
        if (message && generic) return null;
        if (!generic && !PaymentParser.isServiceTitle(pkg, title)
                && !PaymentParser.looksLikeReceipt(pkg, title, "")) return null;
        Matcher prefix = TICKER_PREFIX.matcher(ticker);
        if (prefix.matches() && PaymentParser.isServiceTitle(pkg, prefix.group(1))) {
            if (generic) title = prefix.group(1);
            ticker = prefix.group(2);
        } else if (title.isEmpty()) {
            // A titleless ticker must itself have the form of a complete receipt heading.
            title = ticker;
            ticker = "";
        }
        return PaymentParser.parse(pkg, title, ticker) == null ? null : new ReceiptNotification(title, ticker, time, null);
    }

    private static boolean differentViews(String title, String... parts) {
        PaymentParser.Payment found = PaymentParser.parse(PaymentParser.ALIPAY, title, "");
        for (String part : parts) {
            if (part.isEmpty()) continue;
            PaymentParser.Payment next = PaymentParser.parse(PaymentParser.ALIPAY, title, part);
            if (different(found, next)) return true;
            if (next != null && (found == null || found.order.isEmpty())) found = next;
        }
        return false;
    }

    private static boolean different(PaymentParser.Payment a, PaymentParser.Payment b) {
        return a != null && b != null && (a.cents != b.cents || a.refund != b.refund
                || (!a.order.isEmpty() && !b.order.isEmpty() && !a.order.equals(b.order)));
    }

    private static ReceiptNotification latestMessage(String pkg, Bundle extras, String title, long time) {
        String conversation = field(extras, Notification.EXTRA_CONVERSATION_TITLE);
        if (!conversation.isEmpty() && !PaymentParser.isServiceTitle(pkg, conversation)) return skip(time, CHAT);
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0) return skip(time, UNREADABLE);
        ReceiptNotification message = decodeMessage(messages[messages.length - 1], time);
        if (message.skipReason != null) return message;
        String sender = message.title;
        String content = message.body;
        String service = sender;
        if (sender.isEmpty()) {
            // A missing sender can also mean an outgoing chat message. Require explicit
            // service metadata; a generic app label is insufficient in this case.
            service = conversation.isEmpty() ? title : conversation;
            if ("支付宝".equals(service) || "微信".equals(service)) return skip(time, CHAT);
        }
        if (!PaymentParser.isServiceTitle(pkg, service)) return skip(time, CHAT);
        if (content.isEmpty() || UNREAD_COUNT.matcher(content).find()) return skip(time, UNREADABLE);
        // Keep a separate completion title when Android uses the service name as sender.
        if (!service.equals(title) && (PaymentParser.isServiceTitle(pkg, title)
                || title.matches("(?:付款|支付|扣款|消费)成功|退款(?:成功|到账|完成)(?:通知)?"))) {
            content = merge(title, content);
        }
        return new ReceiptNotification(service, content, message.eventTime, null);
    }

    private static ReceiptNotification decodeMessage(Parcelable last, long time) {
        if (!(last instanceof Bundle)) return skip(time, UNREADABLE);
        Bundle packed = (Bundle) last;
        if (packed.getBoolean("remote_input_history")) return skip(time, CHAT);
        String sender, content;
        long sentAt;
        if (Build.VERSION.SDK_INT >= 30) {
            List<Notification.MessagingStyle.Message> parsed =
                    Notification.MessagingStyle.Message.getMessagesFromBundleArray(new Parcelable[]{last});
            if (parsed.isEmpty()) return skip(time, UNREADABLE);
            Notification.MessagingStyle.Message message = parsed.get(0);
            sender = text(message.getSender());
            content = text(message.getText());
            sentAt = message.getTimestamp();
        } else {
            // Before API 30 the public decoder is unavailable. These are the framework's
            // message parcel keys; platforms with Person also write its legacy sender name.
            sender = field(packed, "sender");
            content = field(packed, "text");
            sentAt = packed.getLong("time");
        }
        return new ReceiptNotification(sender, content, sentAt > 0 ? sentAt : time, null);
    }

    private static String inboxBody(String pkg, String title, CharSequence[] rawLines) {
        List<String> lines = new ArrayList<>();
        Set<String> fields = new HashSet<>();
        boolean hasHeading = false;
        boolean hasStandalonePayment = false;
        for (CharSequence rawLine : rawLines) {
            String line = text(rawLine);
            if (line.isEmpty()) continue;
            // InboxStyle rows may represent separate receipts, even at identical amounts.
            // Merge only one heading with distinct, explicitly labeled receipt details.
            if (rawLines.length > 1 && PaymentParser.parse(pkg, title, line) != null) {
                if (hasStandalonePayment) return null;
                hasStandalonePayment = true;
            }
            Matcher detail = INBOX_DETAIL.matcher(line);
            if (detail.matches()) {
                if (!fields.add(detail.group(1))) return null;
            } else if (AMOUNT_ONLY.matcher(line).matches()) {
                if (!fields.add("单列金额")) return null;
            } else if (hasHeading) {
                return null;
            } else {
                if (rawLines.length > 1 && PaymentParser.ALIPAY.equals(pkg)
                        && !PaymentParser.isServiceTitle(pkg, line)
                        && !PaymentParser.looksLikeReceipt(pkg, "支付宝", line)) return null;
                hasHeading = true;
            }
            lines.add(line);
        }
        return String.join("\n", lines);
    }

    private static String merge(String first, String second) {
        if (first.isEmpty() || second.contains(first)) return second;
        if (second.isEmpty() || first.contains(second)) return first;
        return first + "\n" + second;
    }

    private static String field(Bundle extras, String key) {
        return text(extras.getCharSequence(key));
    }

    private static String text(CharSequence value) {
        if (value != null && value.length() > MAX_TEXT) throw new IllegalArgumentException();
        return value == null ? "" : value.toString().trim();
    }
}
