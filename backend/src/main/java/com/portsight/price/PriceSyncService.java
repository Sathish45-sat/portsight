package com.portsight.price;

import com.portsight.dto.response.AssetResponse;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import com.portsight.entity.User;
import com.portsight.exception.AssetNotFoundException;
import com.portsight.exception.PriceSourceUnavailableException;
import com.portsight.mapper.AssetMapper;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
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
    private final UserRepository userRepository;
    private final AmfiMutualFundPriceProvider amfiProvider;
    private final YahooFinanceStockPriceProvider yahooProvider;
    private final RefreshRateLimiter refreshRateLimiter;

    public PriceSyncService(List<PriceProvider> providers,
                            AssetRepository assetRepository,
                            AssetMapper assetMapper,
                            PriceSyncWriter syncWriter) {
        this(providers, assetRepository, assetMapper, syncWriter, null, null, null, null);
    }

    @Autowired
    public PriceSyncService(List<PriceProvider> providers,
                            AssetRepository assetRepository,
                            AssetMapper assetMapper,
                            PriceSyncWriter syncWriter,
                            UserRepository userRepository,
                            AmfiMutualFundPriceProvider amfiProvider,
                            YahooFinanceStockPriceProvider yahooProvider,
                            RefreshRateLimiter refreshRateLimiter) {
        this.providers = providers;
        this.assetRepository = assetRepository;
        this.assetMapper = assetMapper;
        this.syncWriter = syncWriter;
        this.userRepository = userRepository;
        this.amfiProvider = amfiProvider;
        this.yahooProvider = yahooProvider;
        this.refreshRateLimiter = refreshRateLimiter;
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

        if (assetType == AssetType.MUTUAL_FUND && amfiProvider != null) {
            amfiProvider.invalidateCache();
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

    public List<SchemeSearchResult> searchQuotes(String query, AssetType assetType, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int safeLimit = Math.max(1, Math.min(limit, 25));

        if (assetType == AssetType.MUTUAL_FUND) {
            if (amfiProvider == null) {
                return List.of();
            }
            return amfiProvider.searchSchemes(query, safeLimit);
        }

        if (yahooProvider == null) {
            return List.of();
        }
        String trimmed = query.trim().toUpperCase(Locale.ROOT);
        List<String> candidates = trimmed.contains(".")
                ? List.of(trimmed)
                : List.of(trimmed + ".NS", trimmed + ".BO");

        Map<String, PriceQuote> quotes = yahooProvider.fetchQuotes(candidates);
        List<SchemeSearchResult> results = new ArrayList<>();
        for (String candidate : candidates) {
            PriceQuote quote = quotes.get(candidate);
            if (quote != null) {
                results.add(new SchemeSearchResult(
                        candidate,
                        quote.matchedName(),
                        null,
                        null,
                        null,
                        quote.price(),
                        quote.asOf(),
                        AssetType.STOCK,
                        quote.currency()
                ));
            }
        }
        return results;
    }

    public AssetResponse linkProviderSymbol(Long assetId, String userEmail, String rawProviderSymbol) {
        Asset asset = getOwnedAsset(assetId, userEmail);
        String normalized = rawProviderSymbol == null ? "" : rawProviderSymbol.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Provider symbol is required");
        }

        PriceProvider provider = findProvider(asset.getAssetType());
        Map<String, PriceQuote> fetched = provider.fetchQuotes(List.of(normalized));
        PriceQuote quote = fetched.get(normalized);
        if (quote == null || quote.price() == null) {
            throw new IllegalArgumentException(
                    "Could not verify a live INR quote for '" + normalized + "'. Check the code/ticker and try again."
            );
        }

        syncWriter.linkAndSyncAsset(asset.getId(), normalized, quote);
        Asset refreshed = assetRepository.findById(asset.getId())
                .orElseThrow(() -> new AssetNotFoundException("Asset not found with id: " + assetId));
        return assetMapper.toResponse(refreshed);
    }

    public AssetResponse refreshAssetPrice(Long assetId, String userEmail) {
        if (refreshRateLimiter != null) {
            refreshRateLimiter.checkAndConsume(userEmail);
        }
        Asset asset = getOwnedAsset(assetId, userEmail);
        String providerSymbol = asset.getProviderSymbol();
        if (providerSymbol == null || providerSymbol.isBlank()) {
            throw new IllegalArgumentException(
                    "Link a scheme or ticker before refreshing price automatically."
            );
        }

        String normalized = providerSymbol.trim().toUpperCase(Locale.ROOT);
        if (asset.getAssetType() == AssetType.MUTUAL_FUND && amfiProvider != null) {
            amfiProvider.invalidateCache();
        }
        PriceProvider provider = findProvider(asset.getAssetType());
        Map<String, PriceQuote> fetched = provider.fetchQuotes(List.of(normalized));
        PriceQuote quote = fetched.get(normalized);
        if (quote == null || quote.price() == null) {
            throw new PriceSourceUnavailableException(
                    "Price source is temporarily unavailable for '" + normalized + "'. Keeping last known price."
            );
        }

        syncWriter.applyManualRefresh(asset.getId(), quote);
        Asset refreshed = assetRepository.findById(asset.getId())
                .orElseThrow(() -> new AssetNotFoundException("Asset not found with id: " + assetId));
        return assetMapper.toResponse(refreshed);
    }

    public AssetResponse updatePriceMode(Long assetId, String userEmail, PriceMode targetMode) {
        Asset asset = getOwnedAsset(assetId, userEmail);
        if (targetMode == PriceMode.AUTO
                && (asset.getProviderSymbol() == null || asset.getProviderSymbol().isBlank())) {
            throw new IllegalArgumentException(
                    "Link a scheme or ticker first before enabling AUTO price sync."
            );
        }

        PriceSource nextSource = targetMode == PriceMode.MANUAL
                ? PriceSource.MANUAL
                : (asset.getAssetType() == AssetType.MUTUAL_FUND
                        ? PriceSource.MUTUAL_FUND_API
                        : PriceSource.STOCK_API);

        syncWriter.updatePriceMode(asset.getId(), targetMode, nextSource);
        Asset refreshed = assetRepository.findById(asset.getId())
                .orElseThrow(() -> new AssetNotFoundException("Asset not found with id: " + assetId));
        return assetMapper.toResponse(refreshed);
    }

    private Asset getOwnedAsset(Long assetId, String userEmail) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + userEmail));
        return assetRepository.findByIdAndPortfolio_User_Id(assetId, user.getId())
                .orElseThrow(() -> new AssetNotFoundException("Asset not found with id: " + assetId));
    }

    private PriceProvider findProvider(AssetType assetType) {
        return providers.stream()
                .filter(p -> p.supports(assetType))
                .findFirst()
                .orElseThrow(() -> new PriceSourceUnavailableException(
                        "No automated price provider available for " + assetType
                ));
    }
}
