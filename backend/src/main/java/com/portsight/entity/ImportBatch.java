package com.portsight.entity;

import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "import_batches")
@Getter
@Setter
@Builder
public class ImportBatch {

    public ImportBatch() {}

    public ImportBatch(Long id, Portfolio portfolio, String fileName, Integer rowsTotal, Integer rowsImported, LocalDateTime createdAt) {
        this.id = id;
        this.portfolio = portfolio;
        this.fileName = fileName;
        this.rowsTotal = rowsTotal;
        this.rowsImported = rowsImported;
        this.createdAt = createdAt;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "portfolio_id", nullable = false)
    private Portfolio portfolio;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "rows_total", nullable = false)
    private Integer rowsTotal;

    @Column(name = "rows_imported", nullable = false)
    private Integer rowsImported;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
