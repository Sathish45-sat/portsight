package com.portsight.repository;

import com.portsight.entity.Transaction;
import com.portsight.entity.TransactionType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findByAssetIdOrderByTransactionDateDesc(Long assetId);

    List<Transaction> findByAssetIdOrderByTransactionDateAsc(Long assetId);

    List<Transaction> findByAssetId(Long assetId);

    @Query("SELECT t FROM Transaction t WHERE t.asset.portfolio.id = :portfolioId ORDER BY t.transactionDate ASC, t.id ASC")
    List<Transaction> findByAssetPortfolioId(@Param("portfolioId") Long portfolioId);

    boolean existsByAssetIdAndExternalId(Long assetId, String externalId);

    boolean existsByAssetIdAndTransactionTypeAndQuantityAndPricePerUnitAndTransactionDate(
            Long assetId,
            TransactionType transactionType,
            BigDecimal quantity,
            BigDecimal pricePerUnit,
            LocalDateTime transactionDate
    );
}
