package com.portsight.price;

import com.portsight.PortsightApplication;
import com.portsight.dto.request.TransactionRequest;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.Portfolio;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import com.portsight.entity.TransactionType;
import com.portsight.entity.User;
import com.portsight.mapper.AssetMapper;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.PortfolioRepository;
import com.portsight.repository.PortfolioSnapshotRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import com.portsight.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PriceSyncIntegrationTest {

    @Autowired
    private AssetRepository assetRepository;
    @Autowired
    private PortfolioRepository portfolioRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private TransactionRepository transactionRepository;
    @Autowired
    private PortfolioSnapshotRepository snapshotRepository;
    @Autowired
    private PriceSyncWriter syncWriter;
    @Autowired
    private AssetMapper assetMapper;
    @Autowired
    private TransactionService transactionService;

    private User user1;
    private User user2;
    private Portfolio portfolio1;
    private Portfolio portfolio2;

    @BeforeEach
    void setUp() {
        snapshotRepository.deleteAll();
        transactionRepository.deleteAll();
        assetRepository.deleteAll();
        portfolioRepository.deleteAll();
        userRepository.deleteAll();

        user1 = userRepository.save(User.builder().email("sync1@portsight.test").passwordHash("hash").build());
        user2 = userRepository.save(User.builder().email("sync2@portsight.test").passwordHash("hash").build());
        portfolio1 = portfolioRepository.save(Portfolio.builder().user(user1).name("P1").build());
        portfolio2 = portfolioRepository.save(Portfolio.builder().user(user2).name("P2").build());
    }

    @Test
    @DisplayName("Groups distinct provider symbols across users, isolates MANUAL/failed assets, and preserves existing prices")
    void syncByAssetType_deduplicatesSymbolsAndIsolatesManualAndFailures() {
        LocalDateTime oldTime = LocalDateTime.of(2026, 12, 10, 15, 30);

        Asset u1Infy = assetRepository.save(Asset.builder()
                .portfolio(portfolio1).symbol("INFY").name("Infosys").assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("1400.00")).providerSymbol("INFY.NS")
                .priceMode(PriceMode.AUTO).priceSource(PriceSource.STOCK_API).priceUpdatedAt(oldTime)
                .build());

        Asset u2Infy = assetRepository.save(Asset.builder()
                .portfolio(portfolio2).symbol("INFY").name("Infosys").assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("1450.00")).providerSymbol("infy.ns")
                .priceMode(PriceMode.AUTO).priceSource(PriceSource.STOCK_API).priceUpdatedAt(oldTime)
                .build());

        Asset manualTcs = assetRepository.save(Asset.builder()
                .portfolio(portfolio1).symbol("TCS").name("TCS").assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("3500.00")).providerSymbol("TCS.NS")
                .priceMode(PriceMode.MANUAL).priceSource(PriceSource.MANUAL).priceUpdatedAt(oldTime)
                .build());

        Asset failingWipro = assetRepository.save(Asset.builder()
                .portfolio(portfolio1).symbol("WIPRO").name("Wipro").assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("550.00")).providerSymbol("WIPRO.NS")
                .priceMode(PriceMode.AUTO).priceSource(PriceSource.STOCK_API).priceUpdatedAt(oldTime)
                .build());

        AtomicInteger providerInvocations = new AtomicInteger(0);
        AtomicInteger requestedSymbolCount = new AtomicInteger(0);
        LocalDateTime marketTime = LocalDateTime.of(2026, 12, 24, 15, 30);

        PriceProvider stubStockProvider = new PriceProvider() {
            @Override
            public boolean supports(AssetType assetType) {
                return assetType == AssetType.STOCK;
            }

            @Override
            public Map<String, PriceQuote> fetchQuotes(List<String> providerSymbols) {
                providerInvocations.incrementAndGet();
                requestedSymbolCount.set(providerSymbols.size());
                // Only INFY.NS succeeds; WIPRO.NS fails/omitted
                return Map.of("INFY.NS", new PriceQuote(
                        "INFY.NS", "Infosys Ltd", new BigDecimal("1890.00"),
                        marketTime, PriceSource.STOCK_API, "INR"
                ));
            }
        };

        PriceSyncService service = new PriceSyncService(
                List.of(stubStockProvider), assetRepository, assetMapper, syncWriter
        );

        int updated = service.syncByAssetType(AssetType.STOCK);

        assertEquals(1, providerInvocations.get());
        assertEquals(2, requestedSymbolCount.get(), "INFY.NS across 2 users must be deduplicated to 1 symbol (+ WIPRO.NS)");
        assertEquals(2, updated, "Both AUTO INFY.NS assets across users should update");

        Asset refreshedU1 = assetRepository.findById(u1Infy.getId()).orElseThrow();
        Asset refreshedU2 = assetRepository.findById(u2Infy.getId()).orElseThrow();
        Asset refreshedTcs = assetRepository.findById(manualTcs.getId()).orElseThrow();
        Asset refreshedWipro = assetRepository.findById(failingWipro.getId()).orElseThrow();

        assertEquals(0, refreshedU1.getCurrentPrice().compareTo(new BigDecimal("1890.00")));
        assertEquals(marketTime, refreshedU1.getPriceUpdatedAt());
        assertEquals(0, refreshedU2.getCurrentPrice().compareTo(new BigDecimal("1890.00")));

        // MANUAL and failed AUTO assets keep their exact prior prices
        assertEquals(0, refreshedTcs.getCurrentPrice().compareTo(new BigDecimal("3500.00")));
        assertEquals(PriceMode.MANUAL, refreshedTcs.getPriceMode());
        assertEquals(0, refreshedWipro.getCurrentPrice().compareTo(new BigDecimal("550.00")));
        assertEquals(oldTime, refreshedWipro.getPriceUpdatedAt());
    }

    @Test
    @DisplayName("Targeted price sync does not collide with @Version or overwrite concurrent BUY/SELL holdings")
    void syncDuringConcurrentTransaction_noOptimisticLockFailureAndPreservesHoldings() {
        Asset asset = assetRepository.save(Asset.builder()
                .portfolio(portfolio1).symbol("RELIANCE").name("Reliance").assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("2500.00")).providerSymbol("RELIANCE.NS")
                .priceMode(PriceMode.AUTO).priceSource(PriceSource.STOCK_API)
                .priceUpdatedAt(LocalDateTime.of(2026, 12, 23, 15, 30))
                .build());

        // User records BUY 10 @ 2400 -> version increments
        transactionService.recordTransaction(asset.getId(), "sync1@portsight.test",
                new TransactionRequest(TransactionType.BUY, new BigDecimal("10"), new BigDecimal("2400.00"),
                        LocalDateTime.of(2026, 12, 20, 10, 0)));

        // Targeted price sync updates ONLY price columns even though asset @Version moved
        LocalDateTime syncTime = LocalDateTime.of(2026, 12, 24, 15, 30);
        int updated = syncWriter.applyQuotes(AssetType.STOCK, Map.of(
                "RELIANCE.NS",
                new PriceQuote("RELIANCE.NS", "Reliance", new BigDecimal("2750.00"), syncTime, PriceSource.STOCK_API, "INR")
        ));
        assertEquals(1, updated);

        // User immediately executes a SELL 4 @ 2750 without hitting @Version mismatch from sync
        transactionService.recordTransaction(asset.getId(), "sync1@portsight.test",
                new TransactionRequest(TransactionType.SELL, new BigDecimal("4"), new BigDecimal("2750.00"),
                        LocalDateTime.of(2026, 12, 24, 14, 0)));

        Asset finalAsset = assetRepository.findById(asset.getId()).orElseThrow();
        assertEquals(0, finalAsset.getQuantityHeld().compareTo(new BigDecimal("6")));
        assertEquals(0, finalAsset.getAvgBuyPrice().compareTo(new BigDecimal("2400.0000")));
        assertEquals(0, finalAsset.getCurrentPrice().compareTo(new BigDecimal("2750.00")));
    }

    @Test
    @DisplayName("Staleness thresholds: 4 days for stocks, 3 days for funds, MANUAL never stale")
    void stalenessRules_respectFixedIstClockAndPriceMode() {
        // Thursday 2026-12-24 10:00 IST
        Clock clock = Clock.fixed(Instant.parse("2026-12-24T04:30:00Z"), PortsightApplication.IST_ZONE);
        AssetMapper fixedMapper = new AssetMapper(clock);

        // Stock from Dec 20 (4 days ago) -> NOT stale; Dec 19 (5 days ago) -> STALE
        Asset freshWeekendStock = Asset.builder()
                .assetType(AssetType.STOCK).priceMode(PriceMode.AUTO)
                .priceUpdatedAt(LocalDateTime.of(2026, 12, 20, 15, 30)).build();
        Asset staleStock = Asset.builder()
                .assetType(AssetType.STOCK).priceMode(PriceMode.AUTO)
                .priceUpdatedAt(LocalDateTime.of(2026, 12, 19, 15, 30)).build();

        assertFalse(fixedMapper.isPriceStale(freshWeekendStock));
        assertTrue(fixedMapper.isPriceStale(staleStock));

        // Mutual fund from Dec 21 (3 days ago) -> NOT stale; Dec 20 (4 days ago) -> STALE
        Asset freshMf = Asset.builder()
                .assetType(AssetType.MUTUAL_FUND).priceMode(PriceMode.AUTO)
                .priceUpdatedAt(LocalDateTime.of(2026, 12, 21, 0, 0)).build();
        Asset staleMf = Asset.builder()
                .assetType(AssetType.MUTUAL_FUND).priceMode(PriceMode.AUTO)
                .priceUpdatedAt(LocalDateTime.of(2026, 12, 20, 0, 0)).build();

        assertFalse(fixedMapper.isPriceStale(freshMf));
        assertTrue(fixedMapper.isPriceStale(staleMf));

        // MANUAL asset with null or very old updated timestamp is NEVER stale
        Asset manualAsset = Asset.builder()
                .assetType(AssetType.STOCK).priceMode(PriceMode.MANUAL)
                .priceUpdatedAt(null).build();
        assertFalse(fixedMapper.isPriceStale(manualAsset));
    }
}
