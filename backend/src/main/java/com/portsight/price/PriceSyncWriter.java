package com.portsight.price;

import com.portsight.entity.AssetType;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import com.portsight.repository.AssetRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * Isolated transactional writer so HTTP quote fetching runs completely outside DB transactions,
 * and writes use targeted UPDATE queries that never collide with Asset @Version locks.
 */
@Component
public class PriceSyncWriter {

    private final AssetRepository assetRepository;

    public PriceSyncWriter(AssetRepository assetRepository) {
        this.assetRepository = assetRepository;
    }

    @Transactional
    public int applyQuotes(AssetType assetType, Map<String, PriceQuote> quotes) {
        int updatedAssets = 0;
        for (Map.Entry<String, PriceQuote> entry : quotes.entrySet()) {
            PriceQuote quote = entry.getValue();
            if (quote == null || quote.price() == null) {
                continue;
            }
            updatedAssets += assetRepository.updateSyncedPriceByProviderSymbol(
                    assetType,
                    entry.getKey(),
                    quote.price(),
                    quote.source(),
                    quote.asOf()
            );
        }
        return updatedAssets;
    }

    @Transactional
    public void linkAndSyncAsset(Long assetId, String providerSymbol, PriceQuote quote) {
        assetRepository.linkAndUpdatePrice(
                assetId,
                providerSymbol,
                quote.price(),
                quote.source(),
                quote.asOf()
        );
    }

    @Transactional
    public void applyManualRefresh(Long assetId, PriceQuote quote) {
        assetRepository.updateManualRefreshPriceById(
                assetId,
                quote.price(),
                quote.source(),
                quote.asOf()
        );
    }

    @Transactional
    public void updatePriceMode(Long assetId, PriceMode mode, PriceSource source) {
        assetRepository.updatePriceModeById(assetId, mode, source);
    }
}
