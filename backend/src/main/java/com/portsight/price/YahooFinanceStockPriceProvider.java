package com.portsight.price;

import com.portsight.PortsightApplication;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Component
public class YahooFinanceStockPriceProvider implements PriceProvider {

    private static final Logger log = LoggerFactory.getLogger(YahooFinanceStockPriceProvider.class);

    private final PriceHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final boolean enabled;
    private final String chartBaseUrl;
    private final long requestDelayMs;
    private final int maxBatchSize;

    @Autowired
    public YahooFinanceStockPriceProvider(
            PriceHttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${app.price-sync.stocks.enabled:true}") boolean enabled,
            @Value("${app.price-sync.stocks.yahoo-chart-base-url:https://query1.finance.yahoo.com/v8/finance/chart}") String chartBaseUrl,
            @Value("${app.price-sync.stocks.request-delay-ms:250}") long requestDelayMs,
            @Value("${app.price-sync.stocks.max-batch-size:50}") int maxBatchSize) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.enabled = enabled;
        this.chartBaseUrl = chartBaseUrl.endsWith("/") ? chartBaseUrl.substring(0, chartBaseUrl.length() - 1) : chartBaseUrl;
        this.requestDelayMs = requestDelayMs;
        this.maxBatchSize = maxBatchSize;
    }

    @Override
    public boolean supports(AssetType assetType) {
        return assetType == AssetType.STOCK;
    }

    @Override
    public Map<String, PriceQuote> fetchQuotes(List<String> providerSymbols) {
        if (!enabled || providerSymbols == null || providerSymbols.isEmpty()) {
            if (!enabled) {
                log.info("Stock price sync is disabled via app.price-sync.stocks.enabled=false");
            }
            return Map.of();
        }

        Map<String, PriceQuote> results = new LinkedHashMap<>();
        int count = 0;
        for (String rawSymbol : providerSymbols) {
            if (rawSymbol == null || rawSymbol.isBlank()) {
                continue;
            }
            if (count >= maxBatchSize) {
                log.warn("Stock sync batch cap ({}) reached; remaining symbols deferred to next run", maxBatchSize);
                break;
            }
            if (count > 0 && requestDelayMs > 0) {
                try {
                    Thread.sleep(requestDelayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            count++;

            String normalized = rawSymbol.trim().toUpperCase(Locale.ROOT);
            fetchSingleQuote(normalized).ifPresent(quote -> results.put(normalized, quote));
        }
        return results;
    }

    public Optional<PriceQuote> fetchSingleQuote(String providerSymbol) {
        if (!enabled || providerSymbol == null || providerSymbol.isBlank()) {
            return Optional.empty();
        }
        String normalized = providerSymbol.trim().toUpperCase(Locale.ROOT);
        String encoded = URLEncoder.encode(normalized, StandardCharsets.UTF_8);
        String url = chartBaseUrl + "/" + encoded + "?range=1d&interval=1d";

        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                PriceHttpClient.HttpResponseData response = httpClient.get(
                        url,
                        Map.of("Accept", "application/json")
                );
                if (response.statusCode() >= 200 && response.statusCode() < 300 && response.body() != null) {
                    return parseChartQuote(normalized, response.body());
                }
                log.warn("Yahoo Finance returned HTTP {} for '{}' (attempt {}/2)",
                        response.statusCode(), normalized, attempt);
                if (response.statusCode() == 404 || response.statusCode() == 400) {
                    return Optional.empty();
                }
            } catch (Exception ex) {
                log.warn("Yahoo Finance fetch error for '{}' (attempt {}/2): {}",
                        normalized, attempt, ex.getMessage());
            }

            if (attempt == 1 && requestDelayMs > 0) {
                try {
                    Thread.sleep(Math.min(requestDelayMs, 200));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    Optional<PriceQuote> parseChartQuote(String requestedSymbol, String jsonBody) {
        try {
            JsonNode root = objectMapper.readTree(jsonBody);
            JsonNode chart = root.path("chart");
            if (!chart.path("error").isMissingNode() && !chart.path("error").isNull()) {
                log.warn("Yahoo chart error for '{}': {}", requestedSymbol, chart.path("error").toString());
                return Optional.empty();
            }

            JsonNode resultArray = chart.path("result");
            if (!resultArray.isArray() || resultArray.isEmpty()) {
                return Optional.empty();
            }

            JsonNode meta = resultArray.get(0).path("meta");
            String currency = meta.path("currency").asString("");
            if (!"INR".equalsIgnoreCase(currency)) {
                log.warn("Skipping quote for '{}': expected INR currency, got '{}'", requestedSymbol, currency);
                return Optional.empty();
            }

            JsonNode priceNode = meta.path("regularMarketPrice");
            if (priceNode.isMissingNode() || priceNode.isNull() || !priceNode.isNumber()) {
                return Optional.empty();
            }
            BigDecimal price = priceNode.decimalValue();
            if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
                return Optional.empty();
            }

            LocalDateTime asOf;
            JsonNode timeNode = meta.path("regularMarketTime");
            if (timeNode.isIntegralNumber() && timeNode.asLong() > 0) {
                asOf = Instant.ofEpochSecond(timeNode.asLong())
                        .atZone(PortsightApplication.IST_ZONE)
                        .toLocalDateTime();
            } else {
                asOf = LocalDateTime.now(clock.withZone(PortsightApplication.IST_ZONE));
            }

            String matchedName = meta.path("longName").asString("");
            if (matchedName.isBlank()) {
                matchedName = meta.path("shortName").asString(requestedSymbol);
            }

            return Optional.of(new PriceQuote(
                    requestedSymbol,
                    matchedName,
                    price,
                    asOf,
                    PriceSource.STOCK_API,
                    "INR"
            ));
        } catch (Exception ex) {
            log.warn("Failed to parse Yahoo chart JSON for '{}': {}", requestedSymbol, ex.getMessage());
            return Optional.empty();
        }
    }
}
