package com.portsight.price;

import com.portsight.entity.AssetType;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record SchemeSearchResult(
        String providerSymbol,
        String name,
        String plan,
        String option,
        String isin,
        BigDecimal latestNav,
        LocalDateTime asOf,
        AssetType assetType,
        String currency
) {
}
