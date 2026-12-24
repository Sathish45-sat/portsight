package com.portsight.price;

import com.portsight.PortsightApplication;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AmfiMutualFundPriceProviderTest {

    private static final String SAMPLE_NAV_ALL = """
            Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date
            
            Open Ended Schemes(Equity Scheme - Flexi Cap Fund)
            PPFAS Mutual Fund
            122639;INF879O01027;-;Parag Parikh Flexi Cap Fund - Direct Plan - Growth;84.1234;23-Dec-2026
            122640;INF879O01019;-;Parag Parikh Flexi Cap Fund - Regular Plan - Growth;76.5432;23-Dec-2026
            122641;INF879O01035;INF879O01043;Parag Parikh Flexi Cap Fund - Direct Plan - IDCW;45.1000;23-Dec-2026
            119598;INF179K01BB8;-;HDFC Mid-Cap Opportunities Fund - Direct Plan - Growth Option;N.A.;23-Dec-2026
            119599;INF179K01BC6;-;HDFC Mid-Cap Opportunities Fund - Zero NAV Case;0;23-Dec-2026
            MalformedShortLine;123
            """;

    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-24T06:00:00Z"),
            PortsightApplication.IST_ZONE
    );

    @Test
    @DisplayName("Parses valid AMFI NAVAll.txt rows, ignores headers/blank lines/N.A./zero NAVs, and caches download")
    void fetchQuotes_parsesFixtureAndIgnoresInvalidRows() {
        AtomicInteger httpCalls = new AtomicInteger(0);
        PriceHttpClient stubClient = (url, headers) -> {
            httpCalls.incrementAndGet();
            return new PriceHttpClient.HttpResponseData(200, SAMPLE_NAV_ALL);
        };

        AmfiMutualFundPriceProvider provider = new AmfiMutualFundPriceProvider(
                stubClient, FIXED_CLOCK, true, "https://example.test/NAVAll.txt", 30
        );

        assertTrue(provider.supports(AssetType.MUTUAL_FUND));
        assertFalse(provider.supports(AssetType.STOCK));

        Map<String, PriceQuote> quotes = provider.fetchQuotes(List.of("122639", "119598", "119599", "INF879O01019", "999999"));

        assertEquals(1, httpCalls.get(), "AMFI NAVAll.txt should be downloaded once per batch");
        assertEquals(2, quotes.size());

        PriceQuote directQuote = quotes.get("122639");
        assertNotNull(directQuote);
        assertEquals(0, directQuote.price().compareTo(new BigDecimal("84.1234")));
        assertEquals(LocalDateTime.of(2026, 12, 23, 0, 0), directQuote.asOf());
        assertEquals(PriceSource.MUTUAL_FUND_API, directQuote.source());

        PriceQuote regularViaIsin = quotes.get("INF879O01019");
        assertNotNull(regularViaIsin);
        assertEquals(0, regularViaIsin.price().compareTo(new BigDecimal("76.5432")));

        // N.A., zero NAV, and unknown scheme codes are omitted cleanly
        assertFalse(quotes.containsKey("119598"));
        assertFalse(quotes.containsKey("119599"));
        assertFalse(quotes.containsKey("999999"));
    }

    @Test
    @DisplayName("Scheme search returns plan (Direct/Regular) and option (Growth/IDCW) metadata without re-downloading within TTL")
    void searchSchemes_distinguishesPlansAndReusesCache() {
        AtomicInteger httpCalls = new AtomicInteger(0);
        PriceHttpClient stubClient = (url, headers) -> {
            httpCalls.incrementAndGet();
            return new PriceHttpClient.HttpResponseData(200, SAMPLE_NAV_ALL);
        };

        AmfiMutualFundPriceProvider provider = new AmfiMutualFundPriceProvider(
                stubClient, FIXED_CLOCK, true, "https://example.test/NAVAll.txt", 30
        );

        List<SchemeSearchResult> results = provider.searchSchemes("Parag Parikh", 10);
        provider.searchSchemes("122640", 10);

        assertEquals(1, httpCalls.get(), "Catalog should stay cached during search calls");
        assertEquals(3, results.size());
        assertEquals("Direct", results.get(0).plan());
        assertEquals("Growth", results.get(0).option());
        assertEquals("Regular", results.get(1).plan());
        assertEquals("Growth", results.get(1).option());
        assertEquals("Direct", results.get(2).plan());
        assertEquals("IDCW", results.get(2).option());
    }
}
