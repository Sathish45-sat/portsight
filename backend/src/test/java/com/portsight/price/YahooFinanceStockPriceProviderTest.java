package com.portsight.price;

import com.portsight.PortsightApplication;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class YahooFinanceStockPriceProviderTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-24T06:00:00Z"),
            PortsightApplication.IST_ZONE
    );

    private static final String VALID_INR_RESPONSE = """
            {
              "chart": {
                "result": [
                  {
                    "meta": {
                      "currency": "INR",
                      "symbol": "INFY.NS",
                      "regularMarketPrice": 1850.55,
                      "regularMarketTime": 1766566800,
                      "longName": "Infosys Limited"
                    }
                  }
                ],
                "error": null
              }
            }
            """;

    private static final String WRONG_CURRENCY_RESPONSE = """
            {
              "chart": {
                "result": [
                  {
                    "meta": {
                      "currency": "USD",
                      "symbol": "AAPL",
                      "regularMarketPrice": 230.00
                    }
                  }
                ],
                "error": null
              }
            }
            """;

    private static final String NULL_PRICE_RESPONSE = """
            {
              "chart": {
                "result": [
                  {
                    "meta": {
                      "currency": "INR",
                      "symbol": "BAD.NS",
                      "regularMarketPrice": null
                    }
                  }
                ],
                "error": null
              }
            }
            """;

    private static final String EMPTY_RESULT_RESPONSE = """
            {
              "chart": {
                "result": [],
                "error": null
              }
            }
            """;

    @Test
    @DisplayName("Parses valid INR quote with IST market time, skips USD/null/empty errors without failing batch")
    void fetchQuotes_handlesMixedValidAndErrorFixtures() {
        PriceHttpClient stubClient = (url, headers) -> {
            assertTrue(headers.containsKey("Accept"));
            if (url.contains("INFY.NS")) {
                return new PriceHttpClient.HttpResponseData(200, VALID_INR_RESPONSE);
            }
            if (url.contains("AAPL")) {
                return new PriceHttpClient.HttpResponseData(200, WRONG_CURRENCY_RESPONSE);
            }
            if (url.contains("NULLPX.NS")) {
                return new PriceHttpClient.HttpResponseData(200, NULL_PRICE_RESPONSE);
            }
            return new PriceHttpClient.HttpResponseData(200, EMPTY_RESULT_RESPONSE);
        };

        YahooFinanceStockPriceProvider provider = new YahooFinanceStockPriceProvider(
                stubClient, new ObjectMapper(), FIXED_CLOCK,
                true, "https://yahoo.test/v8/finance/chart", 0, 50
        );

        assertTrue(provider.supports(AssetType.STOCK));
        assertFalse(provider.supports(AssetType.MUTUAL_FUND));

        Map<String, PriceQuote> quotes = provider.fetchQuotes(
                List.of("INFY.NS", "AAPL", "NULLPX.NS", "MISSING.NS")
        );

        assertEquals(1, quotes.size());
        PriceQuote infy = quotes.get("INFY.NS");
        assertNotNull(infy);
        assertEquals(0, infy.price().compareTo(new BigDecimal("1850.55")));
        assertEquals("Infosys Limited", infy.matchedName());
        assertEquals(PriceSource.STOCK_API, infy.source());
        assertEquals(
                Instant.ofEpochSecond(1766566800L).atZone(PortsightApplication.IST_ZONE).toLocalDateTime(),
                infy.asOf()
        );
    }

    @Test
    @DisplayName("Kill switch disabled skips all Yahoo HTTP calls and respects batch cap")
    void fetchQuotes_killSwitchAndBatchCap() {
        AtomicInteger calls = new AtomicInteger(0);
        PriceHttpClient countingClient = (url, headers) -> {
            calls.incrementAndGet();
            return new PriceHttpClient.HttpResponseData(200, VALID_INR_RESPONSE);
        };

        YahooFinanceStockPriceProvider disabledProvider = new YahooFinanceStockPriceProvider(
                countingClient, new ObjectMapper(), FIXED_CLOCK,
                false, "https://yahoo.test/v8/finance/chart", 0, 50
        );
        assertTrue(disabledProvider.fetchQuotes(List.of("INFY.NS")).isEmpty());
        assertEquals(0, calls.get());

        YahooFinanceStockPriceProvider cappedProvider = new YahooFinanceStockPriceProvider(
                countingClient, new ObjectMapper(), FIXED_CLOCK,
                true, "https://yahoo.test/v8/finance/chart", 0, 2
        );
        Map<String, PriceQuote> cappedQuotes = cappedProvider.fetchQuotes(List.of("INFY.NS", "TCS.NS", "WIPRO.NS"));
        assertEquals(2, calls.get());
        assertEquals(2, cappedQuotes.size());
    }
}
