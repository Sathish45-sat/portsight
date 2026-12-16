package com.portsight.dto.response;

import com.portsight.entity.AssetType;
import com.portsight.entity.TransactionType;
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
public class ImportPreviewRowResponse {
    private int lineNumber;
    private LocalDateTime transactionDate;
    private String symbol;
    private String assetName;
    private AssetType assetType;
    private TransactionType transactionType;
    private BigDecimal quantity;
    private BigDecimal pricePerUnit;
    private String externalId;
    private boolean newAsset;
}
