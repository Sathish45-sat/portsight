package com.portsight.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "transactions")
@Getter
@Setter
@Builder
public class Transaction {

    public Transaction() {}

    public Transaction(Long id, Asset asset, TransactionType transactionType, BigDecimal quantity, BigDecimal pricePerUnit, LocalDateTime transactionDate, LocalDateTime createdAt) {
        this(id, asset, transactionType, quantity, pricePerUnit, transactionDate, createdAt, null, null);
    }

    public Transaction(Long id, Asset asset, TransactionType transactionType, BigDecimal quantity, BigDecimal pricePerUnit, LocalDateTime transactionDate, LocalDateTime createdAt, ImportBatch importBatch, String externalId) {
        this(id, asset, transactionType, quantity, pricePerUnit, transactionDate, createdAt, importBatch, externalId, false);
    }

    public Transaction(Long id, Asset asset, TransactionType transactionType, BigDecimal quantity, BigDecimal pricePerUnit, LocalDateTime transactionDate, LocalDateTime createdAt, ImportBatch importBatch, String externalId, boolean openingBalance) {
        this.id = id;
        this.asset = asset;
        this.transactionType = transactionType;
        this.quantity = quantity;
        this.pricePerUnit = pricePerUnit;
        this.transactionDate = transactionDate;
        this.createdAt = createdAt;
        this.importBatch = importBatch;
        this.externalId = externalId;
        this.openingBalance = openingBalance;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "asset_id", nullable = false)
    private Asset asset;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 10)
    private TransactionType transactionType;

    @Column(nullable = false, precision = 18, scale = 6)
    private BigDecimal quantity;

    @Column(name = "price_per_unit", nullable = false, precision = 18, scale = 4)
    private BigDecimal pricePerUnit;

    @Column(name = "transaction_date", nullable = false)
    private LocalDateTime transactionDate;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "import_batch_id")
    private ImportBatch importBatch;

    @Column(name = "external_id", length = 128)
    private String externalId;

    @Builder.Default
    @Column(name = "is_opening_balance", nullable = false)
    private boolean openingBalance = false;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
