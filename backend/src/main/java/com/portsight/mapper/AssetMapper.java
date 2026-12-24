package com.portsight.mapper;

import com.portsight.PortsightApplication;
import com.portsight.dto.request.AssetRequest;
import com.portsight.dto.response.AssetResponse;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.Portfolio;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Component
public class AssetMapper {

    public static final int STOCK_STALE_DAYS = 4;
    public static final int MUTUAL_FUND_STALE_DAYS = 3;

    private final Clock clock;

    public AssetMapper() {
        this(Clock.system(PortsightApplication.IST_ZONE));
    }

    @Autowired
    public AssetMapper(Clock clock) {
        this.clock = clock;
    }

    public Asset toEntity(AssetRequest request, Portfolio portfolio) {
        LocalDateTime nowIst = LocalDateTime.now(clock.withZone(PortsightApplication.IST_ZONE));
        BigDecimal price = request.getCurrentPrice();
        boolean hasInitialPrice = price != null && price.compareTo(BigDecimal.ZERO) > 0;
        return Asset.builder()
                .portfolio(portfolio)
                .symbol(request.getSymbol().trim().toUpperCase())
                .name(request.getName().trim())
                .assetType(request.getAssetType())
                .currentPrice(price)
                .avgBuyPrice(BigDecimal.ZERO)
                .quantityHeld(BigDecimal.ZERO)
                .priceSource(PriceSource.MANUAL)
                .priceMode(PriceMode.MANUAL)
                .priceUpdatedAt(hasInitialPrice ? nowIst : null)
                .build();
    }

    public AssetResponse toResponse(Asset asset) {
        return AssetResponse.builder()
                .id(asset.getId())
                .symbol(asset.getSymbol())
                .name(asset.getName())
                .assetType(asset.getAssetType())
                .currentPrice(asset.getCurrentPrice())
                .avgBuyPrice(asset.getAvgBuyPrice())
                .quantityHeld(asset.getQuantityHeld())
                .providerSymbol(asset.getProviderSymbol())
                .priceSource(asset.getPriceSource() != null ? asset.getPriceSource() : PriceSource.MANUAL)
                .priceUpdatedAt(asset.getPriceUpdatedAt())
                .priceMode(asset.getPriceMode() != null ? asset.getPriceMode() : PriceMode.MANUAL)
                .stale(isPriceStale(asset))
                .createdAt(asset.getCreatedAt())
                .build();
    }

    public boolean isPriceStale(Asset asset) {
        if (asset.getPriceMode() != PriceMode.AUTO) {
            return false;
        }
        if (asset.getPriceUpdatedAt() == null) {
            return true;
        }
        LocalDate todayIst = LocalDate.now(clock.withZone(PortsightApplication.IST_ZONE));
        int thresholdDays = asset.getAssetType() == AssetType.MUTUAL_FUND
                ? MUTUAL_FUND_STALE_DAYS
                : STOCK_STALE_DAYS;
        return asset.getPriceUpdatedAt().toLocalDate().isBefore(todayIst.minusDays(thresholdDays));
    }
}
