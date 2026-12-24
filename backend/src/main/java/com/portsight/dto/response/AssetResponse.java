package com.portsight.dto.response;

import com.portsight.entity.AssetType;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssetResponse {

    private Long id;
    private String symbol;
    private String name;
    private AssetType assetType;
    private BigDecimal currentPrice;
    private BigDecimal avgBuyPrice;
    private BigDecimal quantityHeld; // how much stock currently own
    private String providerSymbol;
    private PriceSource priceSource;
    private LocalDateTime priceUpdatedAt;
    private PriceMode priceMode;
    private boolean stale;
    private LocalDateTime createdAt;
}
