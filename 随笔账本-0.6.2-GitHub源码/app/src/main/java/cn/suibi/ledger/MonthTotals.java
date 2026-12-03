package cn.suibi.ledger;

import java.math.BigDecimal;
import java.util.List;

/** Totals for the selected calendar month. Refunds belong to their receipt month. */
final class MonthTotals {
    final BigDecimal spent;
    final BigDecimal refunded;
    final BigDecimal net;
    final BigDecimal income;
    final BigDecimal balance;

    private MonthTotals(BigDecimal spent, BigDecimal refunded, BigDecimal income) {
        this.spent = spent;
        this.refunded = refunded;
        this.net = spent.subtract(refunded);
        this.income = income;
        this.balance = income.subtract(net);
    }

    static MonthTotals of(List<Store.Entry> entries) {
        BigDecimal spent = BigDecimal.valueOf(0, 2);
        BigDecimal refunded = BigDecimal.valueOf(0, 2);
        BigDecimal income = BigDecimal.valueOf(0, 2);
        for (Store.Entry entry : entries) {
            BigDecimal value = BigDecimal.valueOf(entry.cents, 2);
            if (entry.refund) refunded = refunded.add(value);
            else if (entry.income) income = income.add(value);
            else spent = spent.add(value);
        }
        return new MonthTotals(spent, refunded, income);
    }
}
