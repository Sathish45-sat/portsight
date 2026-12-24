package com.portsight.price;

import com.portsight.entity.AssetType;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Fallback marker provider for manually priced assets. Never fetches external quotes.
 */
@Component
public class ManualPriceProvider implements PriceProvider {

    @Override
    public boolean supports(AssetType assetType) {
        return false;
    }

    @Override
    public Map<String, PriceQuote> fetchQuotes(List<String> providerSymbols) {
        return Map.of();
    }
}
