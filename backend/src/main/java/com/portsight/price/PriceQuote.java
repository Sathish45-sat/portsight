package com.portsight.price;

import com.portsight.entity.PriceSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PriceQuote(
        String providerSymbol,
        String matchedName,
        BigDecimal price,
        LocalDateTime asOf,
        PriceSource source,
        String currency
) {
}
