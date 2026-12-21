package com.portsight.analytics.costbasis;

import com.portsight.entity.Transaction;
import com.portsight.entity.TransactionType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;

@Component
public class WeightedAverageCostStrategy implements CostBasisStrategy {

    public static final int INTERNAL_SCALE = 10;
    public static final int CACHE_SCALE = 4;
    public static final int DISPLAY_SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    public static final Comparator<Transaction> CHRONOLOGICAL_ORDER =
            Comparator.comparing(Transaction::getTransactionDate)
                    .thenComparing(Transaction::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    @Override
    public BigDecimal calculateAverageBuyPrice(List<Transaction> transactions) {
        if (transactions == null || transactions.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return replay(transactions).avgBuyPrice().setScale(CACHE_SCALE, ROUNDING);
    }

    @Override
    public BigDecimal calculateRealizedProfit(List<Transaction> transactions) {
        if (transactions == null || transactions.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return replay(transactions).realizedProfit().setScale(DISPLAY_SCALE, ROUNDING);
    }

    private ReplayResult replay(List<Transaction> transactions) {
        List<Transaction> sorted = transactions.stream()
                .sorted(CHRONOLOGICAL_ORDER)
                .toList();

        BigDecimal runningQty = BigDecimal.ZERO;
        BigDecimal runningAvgBuyPrice = BigDecimal.ZERO;
        BigDecimal totalRealizedProfit = BigDecimal.ZERO;

        for (Transaction tx : sorted) {
            if (tx.getTransactionType() == TransactionType.BUY) {
                BigDecimal newQty = runningQty.add(tx.getQuantity());
                BigDecimal totalCost = runningQty.multiply(runningAvgBuyPrice)
                        .add(tx.getQuantity().multiply(tx.getPricePerUnit()));

                runningAvgBuyPrice = totalCost.divide(newQty, INTERNAL_SCALE, ROUNDING);
                runningQty = newQty;
            } else if (tx.getTransactionType() == TransactionType.SELL) {
                BigDecimal profitPerUnit = tx.getPricePerUnit().subtract(runningAvgBuyPrice);
                BigDecimal saleProfit = tx.getQuantity().multiply(profitPerUnit);

                totalRealizedProfit = totalRealizedProfit.add(saleProfit);

                runningQty = runningQty.subtract(tx.getQuantity());
                if (runningQty.compareTo(BigDecimal.ZERO) == 0) {
                    runningAvgBuyPrice = BigDecimal.ZERO;
                }
            }
        }

        return new ReplayResult(runningQty, runningAvgBuyPrice, totalRealizedProfit);
    }

    private record ReplayResult(BigDecimal quantityHeld, BigDecimal avgBuyPrice, BigDecimal realizedProfit) {
    }
}
