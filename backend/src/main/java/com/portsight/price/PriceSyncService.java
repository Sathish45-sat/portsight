package com.portsight.price;

import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceMode;
import com.portsight.mapper.AssetMapper;
import com.portsight.repository.AssetRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class PriceSyncService {

    private static final Logger log = LoggerFactory.getLogger(PriceSyncService.class);

    private final List<PriceProvider> providers;
    private final AssetRepository assetRepository;
    private final AssetMapper assetMapper;
    private final PriceSyncWriter syncWriter;

    public PriceSyncService(List<PriceProvider> providers,
                            AssetRepository assetRepository,
                            AssetMapper assetMapper,
                            PriceSyncWriter syncWriter) {
        this.providers = providers;
        this.assetRepository = assetRepository;
        this.assetMapper = assetMapper;
        this.syncWriter = syncWriter;
    }

    public int syncByAssetType(AssetType assetType) {
        PriceProvider provider = providers.stream()
                .filter(p -> p.supports(assetType))
                .findFirst()
                .orElse(null);
        if (provider == null) {
            return 0;
        }

        List<Asset> autoAssets = assetRepository
                .findByPriceModeAndAssetTypeAndProviderSymbolIsNotNull(PriceMode.AUTO, assetType);
        if (autoAssets.isEmpty()) {
            return 0;
        }

        List<String> distinctSymbols = autoAssets.stream()
                .map(Asset::getProviderSymbol)
                .filter(s -> s != null && !s.isBlank())
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .distinct()
                .toList();
        if (distinctSymbols.isEmpty()) {
            return 0;
        }

        Map<String, PriceQuote> quotes = provider.fetchQuotes(distinctSymbols);
        if (quotes.isEmpty()) {
            return 0;
        }

        int updatedRows = syncWriter.applyQuotes(assetType, quotes);
        log.info("Price sync for {} updated {} asset(s) across {} distinct symbol(s)",
                assetType, updatedRows, quotes.size());
        return updatedRows;
    }

    public int syncAllStale() {
        List<Asset> autoAssets = assetRepository.findByPriceModeAndProviderSymbolIsNotNull(PriceMode.AUTO);
        Set<AssetType> staleTypes = new LinkedHashSet<>();
        for (Asset asset : autoAssets) {
            if (asset.getProviderSymbol() != null && !asset.getProviderSymbol().isBlank()
                    && assetMapper.isPriceStale(asset)) {
                staleTypes.add(asset.getAssetType());
            }
        }
        int totalUpdated = 0;
        for (AssetType type : staleTypes) {
            totalUpdated += syncByAssetType(type);
        }
        return totalUpdated;
    }
}
