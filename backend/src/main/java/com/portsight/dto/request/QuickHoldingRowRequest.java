package com.portsight.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuickHoldingRowRequest {
    private Integer rowNumber;
    private String symbol;
    private String name;
    private String assetType;
    private String quantity;
    private String avgBuyPrice;
    private String currentPrice;
    private String asOfDate;
}
