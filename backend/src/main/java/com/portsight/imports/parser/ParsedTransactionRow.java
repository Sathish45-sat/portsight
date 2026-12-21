package com.portsight.imports.parser;

import com.portsight.entity.AssetType;
import com.portsight.entity.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ParsedTransactionRow(
        int lineNumber,
        LocalDateTime transactionDate,
        String symbol,
        String assetName,
        AssetType assetType,
        TransactionType transactionType,
        BigDecimal quantity,
        BigDecimal pricePerUnit,
        String externalId,
        boolean externalIdExplicit,
        BigDecimal currentPrice,
        boolean openingBalance
) {
    public ParsedTransactionRow(
            int lineNumber,
            LocalDateTime transactionDate,
            String symbol,
            AssetType assetType,
            TransactionType transactionType,
            BigDecimal quantity,
            BigDecimal pricePerUnit,
            String externalId) {
        this(lineNumber, transactionDate, symbol, null, assetType, transactionType,
                quantity, pricePerUnit, externalId, false, null, false);
    }

    public ParsedTransactionRow(
            int lineNumber,
            LocalDateTime transactionDate,
            String symbol,
            String assetName,
            AssetType assetType,
            TransactionType transactionType,
            BigDecimal quantity,
            BigDecimal pricePerUnit,
            String externalId,
            boolean externalIdExplicit,
            BigDecimal currentPrice) {
        this(lineNumber, transactionDate, symbol, assetName, assetType, transactionType,
                quantity, pricePerUnit, externalId, externalIdExplicit, currentPrice, false);
    }
}
