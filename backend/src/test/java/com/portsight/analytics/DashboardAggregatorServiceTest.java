package com.portsight.analytics;

import com.portsight.PortsightApplication;
import com.portsight.analytics.costbasis.WeightedAverageCostStrategy;
import com.portsight.dto.response.DashboardResponse;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.Portfolio;
import com.portsight.entity.PortfolioSnapshot;
import com.portsight.entity.User;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.PortfolioRepository;
import com.portsight.repository.PortfolioSnapshotRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardAggregatorServiceTest {

    private static final Clock FIXED_IST_CLOCK = Clock.fixed(
            Instant.parse("2026-12-24T06:00:00Z"),
            PortsightApplication.IST_ZONE
    );

    @Mock
    private PortfolioRepository portfolioRepository;
    @Mock
    private AssetRepository assetRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private PortfolioSnapshotRepository snapshotRepository;
    @Mock
    private UserRepository userRepository;

    private DashboardAggregatorService dashboardService;

    private User user;
    private Portfolio portfolio;
    private LocalDate todayIst;

    @BeforeEach
    void setUp() {
        ValuationEngine valuationEngine = new ValuationEngine();
        ProfitEngine profitEngine = new ProfitEngine(new WeightedAverageCostStrategy());
        AllocationEngine allocationEngine = new AllocationEngine(valuationEngine);
        PerformanceEngine performanceEngine = new PerformanceEngine(valuationEngine);

        dashboardService = new DashboardAggregatorService(
                portfolioRepository,
                assetRepository,
                transactionRepository,
                snapshotRepository,
                userRepository,
                valuationEngine,
                profitEngine,
                allocationEngine,
                performanceEngine,
                FIXED_IST_CLOCK
        );

        user = User.builder().id(1L).email("alice@example.com").passwordHash("hash").build();
        portfolio = Portfolio.builder().id(10L).user(user).name("Core Portfolio").build();
        todayIst = LocalDate.now(FIXED_IST_CLOCK);

        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(portfolioRepository.findByIdAndUserId(10L, 1L)).thenReturn(Optional.of(portfolio));
    }

    @Test
    @DisplayName("Empty portfolio returns zeroed metrics and empty lists without exceptions")
    void getDashboard_emptyPortfolio_noExceptionsOrDivisionByZero() {
        when(assetRepository.findByPortfolioId(10L)).thenReturn(List.of());
        when(transactionRepository.findByAssetPortfolioId(10L)).thenReturn(List.of());
        when(snapshotRepository.findTopByPortfolioIdAndSnapshotDateBeforeOrderBySnapshotDateDesc(10L, todayIst))
                .thenReturn(Optional.empty());
        when(snapshotRepository.findByPortfolioIdOrderBySnapshotDateAsc(10L)).thenReturn(List.of());

        DashboardResponse response = dashboardService.getDashboard(10L, "alice@example.com");

        assertNotNull(response);
        assertEquals(10L, response.getPortfolioId());
        assertEquals(0, response.getTotalPortfolioValue().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalInvestment().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalReturnPercentage().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalUnrealizedProfit().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalRealizedProfit().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalProfit().compareTo(BigDecimal.ZERO));
        assertNull(response.getDailyChange());
        assertNull(response.getDailyChangePercentage());
        assertNull(response.getBestPerformer());
        assertNull(response.getWorstPerformer());
        assertNull(response.getLargestHolding());
        assertTrue(response.getAllocations().isEmpty());
        assertTrue(response.getHoldings().isEmpty());
        assertTrue(response.getRecentSnapshots().isEmpty());
    }

    @Test
    @DisplayName("Zero investment and zero prior snapshot avoid division by zero")
    void getDashboard_zeroInvestmentAndZeroSnapshot_noDivisionByZero() {
        Asset zeroHoldingAsset = Asset.builder()
                .id(100L)
                .portfolio(portfolio)
                .symbol("TCS")
                .name("Tata Consultancy Services")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("3500.00"))
                .avgBuyPrice(BigDecimal.ZERO)
                .quantityHeld(BigDecimal.ZERO)
                .build();

        LocalDate yesterday = todayIst.minusDays(1);
        PortfolioSnapshot zeroSnapshot = PortfolioSnapshot.builder()
                .id(1L)
                .portfolio(portfolio)
                .totalInvestment(BigDecimal.ZERO)
                .currentValue(BigDecimal.ZERO)
                .profitLoss(BigDecimal.ZERO)
                .snapshotDate(yesterday)
                .build();

        when(assetRepository.findByPortfolioId(10L)).thenReturn(List.of(zeroHoldingAsset));
        when(transactionRepository.findByAssetPortfolioId(10L)).thenReturn(List.of());
        when(snapshotRepository.findTopByPortfolioIdAndSnapshotDateBeforeOrderBySnapshotDateDesc(10L, todayIst))
                .thenReturn(Optional.of(zeroSnapshot));
        when(snapshotRepository.findByPortfolioIdOrderBySnapshotDateAsc(10L))
                .thenReturn(List.of(zeroSnapshot));

        DashboardResponse response = dashboardService.getDashboard(10L, "alice@example.com");

        assertNotNull(response);
        assertEquals(0, response.getTotalPortfolioValue().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalInvestment().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getTotalReturnPercentage().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getDailyChange().compareTo(BigDecimal.ZERO));
        assertEquals(0, response.getDailyChangePercentage().compareTo(BigDecimal.ZERO));
        assertEquals(1, response.getAllocations().size());
        assertEquals(0, response.getAllocations().get(0).getAllocationPercentage().compareTo(BigDecimal.ZERO));
        assertEquals(1, response.getHoldings().size());
        assertEquals(0, response.getHoldings().get(0).getReturnPercentage().compareTo(BigDecimal.ZERO));
        assertNull(response.getBestPerformer());
        assertNull(response.getWorstPerformer());
        assertNull(response.getLargestHolding());
        assertEquals(1, response.getRecentSnapshots().size());
    }

    @Test
    @DisplayName("Snapshot lookup uses latest prior snapshot even when yesterday was missed by a sleeping host")
    void getDashboard_missedYesterdaySnapshot_usesLatestPriorSnapshotForDailyChange() {
        Asset asset = Asset.builder()
                .id(101L)
                .portfolio(portfolio)
                .symbol("INFY")
                .name("Infosys")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("1100.00"))
                .avgBuyPrice(new BigDecimal("1000.00"))
                .quantityHeld(new BigDecimal("10"))
                .build();

        LocalDate threeDaysAgo = todayIst.minusDays(3);
        PortfolioSnapshot priorSnapshot = PortfolioSnapshot.builder()
                .id(2L)
                .portfolio(portfolio)
                .totalInvestment(new BigDecimal("10000.00"))
                .currentValue(new BigDecimal("10000.00"))
                .profitLoss(BigDecimal.ZERO)
                .snapshotDate(threeDaysAgo)
                .build();

        when(assetRepository.findByPortfolioId(10L)).thenReturn(List.of(asset));
        when(transactionRepository.findByAssetPortfolioId(10L)).thenReturn(List.of());
        when(snapshotRepository.findTopByPortfolioIdAndSnapshotDateBeforeOrderBySnapshotDateDesc(10L, todayIst))
                .thenReturn(Optional.of(priorSnapshot));
        when(snapshotRepository.findByPortfolioIdOrderBySnapshotDateAsc(10L))
                .thenReturn(List.of(priorSnapshot));

        DashboardResponse response = dashboardService.getDashboard(10L, "alice@example.com");

        assertNotNull(response);
        assertEquals(0, response.getTotalPortfolioValue().compareTo(new BigDecimal("11000.00")));
        assertEquals(0, response.getDailyChange().compareTo(new BigDecimal("1000.00")));
        assertEquals(0, response.getDailyChangePercentage().compareTo(new BigDecimal("10.00")));
        assertEquals(1, response.getRecentSnapshots().size());
    }
}
