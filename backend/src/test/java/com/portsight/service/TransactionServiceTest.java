package com.portsight.service;

import com.portsight.dto.request.TransactionRequest;
import com.portsight.dto.response.TransactionResponse;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.Portfolio;
import com.portsight.entity.Transaction;
import com.portsight.entity.TransactionType;
import com.portsight.entity.User;
import com.portsight.exception.AssetNotFoundException;
import com.portsight.exception.DuplicateTransactionException;
import com.portsight.exception.InsufficientHoldingsException;
import com.portsight.mapper.TransactionMapper;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private AssetRepository assetRepository;
    @Mock
    private UserRepository userRepository;

    private TransactionService transactionService;

    private User owner;
    private Portfolio portfolio;
    private Asset asset;
    private LocalDateTime txTime;

    @BeforeEach
    void setUp() {
        transactionService = new TransactionService(
                transactionRepository,
                assetRepository,
                userRepository,
                new TransactionMapper()
        );

        owner = User.builder().id(1L).email("owner@example.com").passwordHash("hash").build();
        portfolio = Portfolio.builder().id(10L).user(owner).name("Main").build();
        asset = Asset.builder()
                .id(100L)
                .portfolio(portfolio)
                .symbol("AAPL")
                .name("Apple Inc.")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("150.00"))
                .avgBuyPrice(new BigDecimal("100.00"))
                .quantityHeld(new BigDecimal("10"))
                .build();
        txTime = LocalDateTime.of(2026, 10, 15, 11, 30);
    }

    @Test
    @DisplayName("Reject zero and negative quantity")
    void recordTransaction_zeroOrNegativeQuantity_throwsIllegalArgument() {
        TransactionRequest zeroQty = new TransactionRequest(
                TransactionType.BUY, BigDecimal.ZERO, new BigDecimal("100.00"), txTime);
        TransactionRequest negQty = new TransactionRequest(
                TransactionType.BUY, new BigDecimal("-5"), new BigDecimal("100.00"), txTime);

        assertThrows(IllegalArgumentException.class,
                () -> transactionService.recordTransaction(100L, "owner@example.com", zeroQty));
        assertThrows(IllegalArgumentException.class,
                () -> transactionService.recordTransaction(100L, "owner@example.com", negQty));

        verifyNoInteractions(transactionRepository, assetRepository);
    }

    @Test
    @DisplayName("Reject zero and negative price per unit")
    void recordTransaction_zeroOrNegativePrice_throwsIllegalArgument() {
        TransactionRequest zeroPrice = new TransactionRequest(
                TransactionType.BUY, new BigDecimal("5"), BigDecimal.ZERO, txTime);
        TransactionRequest negPrice = new TransactionRequest(
                TransactionType.BUY, new BigDecimal("5"), new BigDecimal("-10.00"), txTime);

        assertThrows(IllegalArgumentException.class,
                () -> transactionService.recordTransaction(100L, "owner@example.com", zeroPrice));
        assertThrows(IllegalArgumentException.class,
                () -> transactionService.recordTransaction(100L, "owner@example.com", negPrice));

        verifyNoInteractions(transactionRepository, assetRepository);
    }

    @Test
    @DisplayName("Selling exact quantityHeld succeeds and resets avgBuyPrice to zero")
    void recordTransaction_sellExactQuantityHeld_succeeds() {
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(assetRepository.findByIdAndPortfolio_User_Id(100L, 1L)).thenReturn(Optional.of(asset));
        when(transactionRepository.existsByAssetIdAndTransactionTypeAndQuantityAndPricePerUnitAndTransactionDate(
                any(), any(), any(), any(), any())).thenReturn(false);
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> {
            Transaction tx = inv.getArgument(0);
            tx.setId(1L);
            return tx;
        });

        TransactionRequest sellAll = new TransactionRequest(
                TransactionType.SELL, new BigDecimal("10"), new BigDecimal("120.00"), txTime);

        TransactionResponse response = transactionService.recordTransaction(100L, "owner@example.com", sellAll);

        assertNotNull(response);
        assertEquals(TransactionType.SELL, response.getTransactionType());
        assertEquals(0, asset.getQuantityHeld().compareTo(BigDecimal.ZERO));
        assertEquals(0, asset.getAvgBuyPrice().compareTo(BigDecimal.ZERO));
        verify(assetRepository).save(asset);
    }

    @Test
    @DisplayName("Selling one unit more than quantityHeld throws InsufficientHoldingsException")
    void recordTransaction_sellOneMoreThanHeld_throwsInsufficientHoldings() {
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(assetRepository.findByIdAndPortfolio_User_Id(100L, 1L)).thenReturn(Optional.of(asset));

        TransactionRequest oversell = new TransactionRequest(
                TransactionType.SELL, new BigDecimal("11"), new BigDecimal("120.00"), txTime);

        assertThrows(InsufficientHoldingsException.class,
                () -> transactionService.recordTransaction(100L, "owner@example.com", oversell));

        verify(transactionRepository, never()).save(any());
        verify(assetRepository, never()).save(any());
    }

    @Test
    @DisplayName("Duplicate transaction submission is rejected")
    void recordTransaction_duplicateSubmission_throwsDuplicateTransactionException() {
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(assetRepository.findByIdAndPortfolio_User_Id(100L, 1L)).thenReturn(Optional.of(asset));
        when(transactionRepository.existsByAssetIdAndTransactionTypeAndQuantityAndPricePerUnitAndTransactionDate(
                100L, TransactionType.BUY, new BigDecimal("5"), new BigDecimal("110.00"), txTime))
                .thenReturn(true);

        TransactionRequest duplicate = new TransactionRequest(
                TransactionType.BUY, new BigDecimal("5"), new BigDecimal("110.00"), txTime);

        assertThrows(DuplicateTransactionException.class,
                () -> transactionService.recordTransaction(100L, "owner@example.com", duplicate));

        verify(transactionRepository, never()).save(any());
        verify(assetRepository, never()).save(any());
    }

    @Test
    @DisplayName("BUY updates weighted avgBuyPrice and quantityHeld correctly")
    void recordTransaction_buy_updatesAvgBuyPriceAndQuantityHeld() {
        asset.setQuantityHeld(new BigDecimal("100"));
        asset.setAvgBuyPrice(new BigDecimal("100.00"));

        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(assetRepository.findByIdAndPortfolio_User_Id(100L, 1L)).thenReturn(Optional.of(asset));
        when(transactionRepository.existsByAssetIdAndTransactionTypeAndQuantityAndPricePerUnitAndTransactionDate(
                any(), any(), any(), any(), any())).thenReturn(false);
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        TransactionRequest buy = new TransactionRequest(
                TransactionType.BUY, new BigDecimal("50"), new BigDecimal("120.00"), txTime);

        transactionService.recordTransaction(100L, "owner@example.com", buy);

        // (100*100 + 50*120) / 150 = 16000 / 150 = 106.6667
        assertEquals(0, asset.getQuantityHeld().compareTo(new BigDecimal("150")));
        assertEquals(0, asset.getAvgBuyPrice().compareTo(new BigDecimal("106.6667")));
        verify(assetRepository).save(asset);
    }

    @Test
    @DisplayName("Partial SELL reduces quantityHeld and leaves avgBuyPrice unchanged")
    void recordTransaction_partialSell_leavesAvgBuyPriceUnchanged() {
        asset.setQuantityHeld(new BigDecimal("100"));
        asset.setAvgBuyPrice(new BigDecimal("106.6700"));

        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(assetRepository.findByIdAndPortfolio_User_Id(100L, 1L)).thenReturn(Optional.of(asset));
        when(transactionRepository.existsByAssetIdAndTransactionTypeAndQuantityAndPricePerUnitAndTransactionDate(
                any(), any(), any(), any(), any())).thenReturn(false);
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        TransactionRequest sell = new TransactionRequest(
                TransactionType.SELL, new BigDecimal("40"), new BigDecimal("130.00"), txTime);

        transactionService.recordTransaction(100L, "owner@example.com", sell);

        assertEquals(0, asset.getQuantityHeld().compareTo(new BigDecimal("60")));
        assertEquals(0, asset.getAvgBuyPrice().compareTo(new BigDecimal("106.6700")));
        verify(assetRepository).save(asset);
    }

    @Test
    @DisplayName("Recording transaction on another user's asset is rejected")
    void recordTransaction_otherUsersAsset_throwsAssetNotFoundException() {
        User otherUser = User.builder().id(2L).email("other@example.com").passwordHash("hash").build();
        when(userRepository.findByEmail("other@example.com")).thenReturn(Optional.of(otherUser));
        when(assetRepository.findByIdAndPortfolio_User_Id(100L, 2L)).thenReturn(Optional.empty());

        TransactionRequest buy = new TransactionRequest(
                TransactionType.BUY, new BigDecimal("5"), new BigDecimal("100.00"), txTime);

        assertThrows(AssetNotFoundException.class,
                () -> transactionService.recordTransaction(100L, "other@example.com", buy));

        verify(transactionRepository, never()).save(any());
        verify(assetRepository, never()).save(any());
    }
}
