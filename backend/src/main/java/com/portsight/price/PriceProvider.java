package com.portsight.price;

import com.portsight.entity.AssetType;

import java.util.List;
import java.util.Map;

/**
 * Fetch-only quote source abstraction. Implementations must never write to the database;
 * failed lookups are omitted or logged per symbol without failing the batch.
 */
public interface PriceProvider {

    boolean supports(AssetType assetType);

    Map<String, PriceQuote> fetchQuotes(List<String> providerSymbols);
}
