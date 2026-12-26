package com.portsight.repository;

import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface AssetRepository extends JpaRepository<Asset, Long> {

    List<Asset> findByPortfolioId(Long portfolioId);

    Optional<Asset> findByIdAndPortfolioId(Long id, Long portfolioId);

    boolean existsByPortfolioIdAndSymbol(Long portfolioId, String symbol);

    Optional<Asset> findByIdAndPortfolio_User_Id(Long id, Long userId);

    List<Asset> findByPriceModeAndAssetTypeAndProviderSymbolIsNotNull(PriceMode priceMode, AssetType assetType);

    List<Asset> findByPriceModeAndProviderSymbolIsNotNull(PriceMode priceMode);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Asset a SET a.currentPrice = :price, a.priceSource = :source, a.priceUpdatedAt = :asOf " +
            "WHERE a.assetType = :assetType AND UPPER(a.providerSymbol) = UPPER(:providerSymbol) " +
            "AND a.priceMode = com.portsight.entity.PriceMode.AUTO")
    int updateSyncedPriceByProviderSymbol(@Param("assetType") AssetType assetType,
                                          @Param("providerSymbol") String providerSymbol,
                                          @Param("price") BigDecimal price,
                                          @Param("source") PriceSource source,
                                          @Param("asOf") LocalDateTime asOf);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Asset a SET a.currentPrice = :price, a.priceSource = :source, a.priceUpdatedAt = :asOf " +
            "WHERE a.id = :id AND a.priceMode = com.portsight.entity.PriceMode.AUTO")
    int updateSyncedPriceById(@Param("id") Long id,
                              @Param("price") BigDecimal price,
                              @Param("source") PriceSource source,
                              @Param("asOf") LocalDateTime asOf);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Asset a SET a.providerSymbol = :providerSymbol, a.priceMode = com.portsight.entity.PriceMode.AUTO, " +
            "a.currentPrice = :price, a.priceSource = :source, a.priceUpdatedAt = :asOf WHERE a.id = :id")
    int linkAndUpdatePrice(@Param("id") Long id,
                           @Param("providerSymbol") String providerSymbol,
                           @Param("price") BigDecimal price,
                           @Param("source") PriceSource source,
                           @Param("asOf") LocalDateTime asOf);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Asset a SET a.currentPrice = :price, a.priceSource = :source, a.priceUpdatedAt = :asOf WHERE a.id = :id")
    int updateManualRefreshPriceById(@Param("id") Long id,
                                     @Param("price") BigDecimal price,
                                     @Param("source") PriceSource source,
                                     @Param("asOf") LocalDateTime asOf);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Asset a SET a.priceMode = :mode, a.priceSource = :source WHERE a.id = :id")
    int updatePriceModeById(@Param("id") Long id,
                            @Param("mode") PriceMode mode,
                            @Param("source") PriceSource source);
}
