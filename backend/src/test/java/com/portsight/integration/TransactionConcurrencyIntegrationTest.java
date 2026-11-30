package com.portsight.integration;

import com.portsight.dto.request.TransactionRequest;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.Portfolio;
import com.portsight.entity.TransactionType;
import com.portsight.entity.User;
import com.portsight.exception.InsufficientHoldingsException;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.PortfolioRepository;
import com.portsight.repository.PortfolioSnapshotRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import com.portsight.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class TransactionConcurrencyIntegrationTest {

    @Autowired
    private TransactionService transactionService;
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

    private Long assetId;
    private final String userEmail = "concurrent@portsight.test";

    @BeforeEach
    void setUp() {
        snapshotRepository.deleteAll();
        transactionRepository.deleteAll();
        assetRepository.deleteAll();
        portfolioRepository.deleteAll();
        userRepository.deleteAll();

        User user = userRepository.save(User.builder()
                .email(userEmail)
                .passwordHash("hashed-password")
                .build());

        Portfolio portfolio = portfolioRepository.save(Portfolio.builder()
                .user(user)
                .name("Concurrency Portfolio")
                .build());

        Asset asset = assetRepository.save(Asset.builder()
                .portfolio(portfolio)
                .symbol("RELIANCE")
                .name("Reliance Industries")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("2500.00"))
                .avgBuyPrice(BigDecimal.ZERO)
                .quantityHeld(BigDecimal.ZERO)
                .build());
        assetId = asset.getId();

        // Seed 10 units via BUY transaction
        transactionService.recordTransaction(assetId, userEmail, TransactionRequest.builder()
                .transactionType(TransactionType.BUY)
                .quantity(new BigDecimal("10"))
                .pricePerUnit(new BigDecimal("2000.00"))
                .transactionDate(LocalDateTime.now().minusDays(1))
                .build());
    }

    @RepeatedTest(10)
    @DisplayName("Concurrent SELL(6) on 10 held units: exactly one succeeds and final quantity is 4")
    void concurrentSells_onlyOneSucceedsAndFinalQuantityIsCorrect() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger expectedFailureCount = new AtomicInteger(0);
        List<Throwable> unexpectedErrors = new ArrayList<>();

        LocalDateTime now = LocalDateTime.now();

        Runnable task1 = createSellTask(
                new TransactionRequest(TransactionType.SELL, new BigDecimal("6"), new BigDecimal("2500.00"), now.minusMinutes(2)),
                readyLatch, startLatch, successCount, expectedFailureCount, unexpectedErrors
        );
        Runnable task2 = createSellTask(
                new TransactionRequest(TransactionType.SELL, new BigDecimal("6"), new BigDecimal("2500.00"), now.minusMinutes(1)),
                readyLatch, startLatch, successCount, expectedFailureCount, unexpectedErrors
        );

        try {
            Future<?> f1 = executor.submit(task1);
            Future<?> f2 = executor.submit(task2);

            assertTrue(readyLatch.await(5, TimeUnit.SECONDS), "Both threads should be ready");
            startLatch.countDown();

            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertTrue(unexpectedErrors.isEmpty(), "Unexpected errors: " + unexpectedErrors);
        assertEquals(1, successCount.get(), "Exactly one concurrent SELL should succeed");
        assertEquals(1, expectedFailureCount.get(), "Exactly one concurrent SELL should fail with conflict/insufficient holdings");

        Asset updatedAsset = assetRepository.findById(assetId).orElseThrow();
        assertEquals(0, updatedAsset.getQuantityHeld().compareTo(new BigDecimal("4")),
                "Final quantityHeld must be 4 after one SELL(6) succeeds on 10 units");
        assertEquals(2, transactionRepository.findByAssetId(assetId).size(),
                "Only the initial BUY and the single winning SELL should be persisted");
    }

    private Runnable createSellTask(TransactionRequest request,
                                    CountDownLatch readyLatch,
                                    CountDownLatch startLatch,
                                    AtomicInteger successCount,
                                    AtomicInteger expectedFailureCount,
                                    List<Throwable> unexpectedErrors) {
        return () -> {
            readyLatch.countDown();
            try {
                startLatch.await();
                transactionService.recordTransaction(assetId, userEmail, request);
                successCount.incrementAndGet();
            } catch (ObjectOptimisticLockingFailureException | InsufficientHoldingsException ex) {
                expectedFailureCount.incrementAndGet();
            } catch (Throwable t) {
                synchronized (unexpectedErrors) {
                    unexpectedErrors.add(t);
                }
            }
        };
    }
}
