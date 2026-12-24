package com.portsight.integration;

import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.Portfolio;
import com.portsight.entity.PortfolioSnapshot;
import com.portsight.entity.Transaction;
import com.portsight.entity.TransactionType;
import com.portsight.entity.User;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.PortfolioRepository;
import com.portsight.repository.PortfolioSnapshotRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import com.portsight.scheduler.PortfolioSnapshotJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PortfolioSnapshotJobIntegrationTest {

    @Autowired
    private PortfolioSnapshotJob snapshotJob;
    @Autowired
    private PortfolioSnapshotRepository snapshotRepository;
    @Autowired
    private TransactionRepository transactionRepository;
    @Autowired
    private AssetRepository assetRepository;
    @Autowired
    private PortfolioRepository portfolioRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private com.portsight.analytics.ValuationEngine valuationEngine;
    @Autowired
    private com.portsight.analytics.ProfitEngine profitEngine;

    private Portfolio populatedPortfolio;
    private Portfolio emptyPortfolio;

    @BeforeEach
    void setUp() {
        snapshotRepository.deleteAll();
        transactionRepository.deleteAll();
        assetRepository.deleteAll();
        portfolioRepository.deleteAll();
        userRepository.deleteAll();

        User user = userRepository.save(User.builder()
                .email("snapshot@portsight.test")
                .passwordHash("hashed")
                .build());

        populatedPortfolio = portfolioRepository.save(Portfolio.builder()
                .user(user)
                .name("Active Portfolio")
                .build());

        emptyPortfolio = portfolioRepository.save(Portfolio.builder()
                .user(user)
                .name("Empty Portfolio")
                .build());

        Asset asset = assetRepository.save(Asset.builder()
                .portfolio(populatedPortfolio)
                .symbol("HDFCBANK")
                .name("HDFC Bank")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("1600.00"))
                .avgBuyPrice(new BigDecimal("1500.00"))
                .quantityHeld(new BigDecimal("10"))
                .build());

        transactionRepository.save(Transaction.builder()
                .asset(asset)
                .transactionType(TransactionType.BUY)
                .quantity(new BigDecimal("10"))
                .pricePerUnit(new BigDecimal("1500.00"))
                .transactionDate(LocalDateTime.now().minusDays(2))
                .build());
    }

    @Test
    @DisplayName("Snapshot job is idempotent, stores the closed day's date, and handles empty portfolios")
    void generateDailySnapshots_idempotent_closedDayDate_andHandlesEmptyPortfolio() {
        LocalDate expectedClosedDate = LocalDate.now().minusDays(1);

        // Call job twice in the same day
        snapshotJob.generateDailySnapshots();
        snapshotJob.generateDailySnapshots();

        List<PortfolioSnapshot> populatedSnapshots =
                snapshotRepository.findByPortfolioIdOrderBySnapshotDateAsc(populatedPortfolio.getId());
        List<PortfolioSnapshot> emptySnapshots =
                snapshotRepository.findByPortfolioIdOrderBySnapshotDateAsc(emptyPortfolio.getId());

        // 1. Running twice creates one row per portfolio, not two
        assertEquals(1, populatedSnapshots.size(), "Should create exactly one snapshot per portfolio");
        assertEquals(1, emptySnapshots.size(), "Empty portfolio should also get exactly one snapshot without crashing");

        // 2. Stored snapshot_date is the day being closed (yesterday)
        PortfolioSnapshot activeSnap = populatedSnapshots.get(0);
        assertEquals(expectedClosedDate, activeSnap.getSnapshotDate(),
                "Midnight snapshot should store the day being closed (yesterday)");
        assertEquals(0, activeSnap.getTotalInvestment().compareTo(new BigDecimal("15000.00")));
        assertEquals(0, activeSnap.getCurrentValue().compareTo(new BigDecimal("16000.00")));
        assertEquals(0, activeSnap.getProfitLoss().compareTo(new BigDecimal("1000.00")));

        // 3. Empty portfolio snapshot has zeroed metrics and expected date
        PortfolioSnapshot emptySnap = emptySnapshots.get(0);
        assertEquals(expectedClosedDate, emptySnap.getSnapshotDate());
        assertEquals(0, emptySnap.getTotalInvestment().compareTo(BigDecimal.ZERO));
        assertEquals(0, emptySnap.getCurrentValue().compareTo(BigDecimal.ZERO));
        assertEquals(0, emptySnap.getProfitLoss().compareTo(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("Snapshot job uses IST date boundary when server Clock is in UTC")
    void generateDailySnapshots_fixedIstBoundary_usesIstClosedDate() {
        // 2026-10-15T18:45:00Z = 2026-10-16T00:15:00+05:30 -> closed day in IST is 2026-10-15
        Clock istBoundaryClock = Clock.fixed(Instant.parse("2026-10-15T18:45:00Z"), ZoneOffset.UTC);
        PortfolioSnapshotJob fixedJob = new PortfolioSnapshotJob(
                portfolioRepository, assetRepository, transactionRepository,
                snapshotRepository, valuationEngine, profitEngine, istBoundaryClock
        );

        fixedJob.generateDailySnapshots();

        assertTrue(snapshotRepository.existsByPortfolioIdAndSnapshotDate(
                populatedPortfolio.getId(), LocalDate.of(2026, 10, 15)));
        assertFalse(snapshotRepository.existsByPortfolioIdAndSnapshotDate(
                populatedPortfolio.getId(), LocalDate.of(2026, 10, 14)));
    }
}
