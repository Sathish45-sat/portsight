package com.portsight.service;

import com.portsight.analytics.costbasis.WeightedAverageCostStrategy;
import com.portsight.dto.request.TransactionRequest;
import com.portsight.dto.response.TransactionResponse;
import com.portsight.entity.Asset;
import com.portsight.entity.ImportBatch;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final AssetRepository assetRepository;
    private final UserRepository userRepository;
    private final TransactionMapper transactionMapper;
    private final WeightedAverageCostStrategy costBasisStrategy;

    public TransactionService(TransactionRepository transactionRepository,
                              AssetRepository assetRepository,
                              UserRepository userRepository,
                              TransactionMapper transactionMapper) {
        this(transactionRepository, assetRepository, userRepository, transactionMapper,
                new WeightedAverageCostStrategy());
    }

    @Autowired
    public TransactionService(TransactionRepository transactionRepository,
                              AssetRepository assetRepository,
                              UserRepository userRepository,
                              TransactionMapper transactionMapper,
                              WeightedAverageCostStrategy costBasisStrategy) {
        this.transactionRepository = transactionRepository;
        this.assetRepository = assetRepository;
        this.userRepository = userRepository;
        this.transactionMapper = transactionMapper;
        this.costBasisStrategy = costBasisStrategy;
    }

    @Transactional
    public TransactionResponse recordTransaction(Long assetId, String userEmail, TransactionRequest request) {
        validatePositiveAmounts(request);

        User user = getUserByEmail(userEmail);

        // Enforce ownership: asset must belong to a portfolio owned by this user
        Asset asset = assetRepository.findByIdAndPortfolio_User_Id(assetId, user.getId())
                .orElseThrow(() -> new AssetNotFoundException("Asset not found with id: " + assetId));

        Transaction savedTransaction = persistTransaction(asset, request, null, null, false, true);
        return transactionMapper.toResponse(savedTransaction);
    }

    /**
     * Records an imported transaction through the shared validation and persistence path.
     * Callers importing backdated rows pass updateCacheImmediately=false and invoke
     * recalculateAssetHoldings once the batch's rows are saved.
     */
    @Transactional
    public Transaction recordImportedTransaction(Asset asset,
                                                 TransactionRequest request,
                                                 ImportBatch importBatch,
                                                 String externalId,
                                                 boolean openingBalance,
                                                 boolean updateCacheImmediately) {
        validatePositiveAmounts(request);
        return persistTransaction(asset, request, importBatch, externalId, openingBalance, updateCacheImmediately);
    }

    /**
     * Recomputes an asset's cached quantityHeld and avgBuyPrice from its full
     * chronologically sorted transaction ledger using the same cost basis strategy
     * used by the Analytics Engine.
     */
    @Transactional
    public void recalculateAssetHoldings(Asset asset) {
        List<Transaction> sorted = transactionRepository.findByAssetIdOrderByTransactionDateAsc(asset.getId())
                .stream()
                .sorted(WeightedAverageCostStrategy.CHRONOLOGICAL_ORDER)
                .toList();

        BigDecimal netQty = BigDecimal.ZERO;
        for (Transaction tx : sorted) {
            if (tx.getTransactionType() == TransactionType.BUY) {
                netQty = netQty.add(tx.getQuantity());
            } else {
                if (tx.getQuantity().compareTo(netQty) > 0) {
                    throw new InsufficientHoldingsException(
                            "Cannot sell more than current holdings. Currently held: "
                                    + netQty + ", requested to sell: " + tx.getQuantity()
                    );
                }
                netQty = netQty.subtract(tx.getQuantity());
            }
        }

        asset.setQuantityHeld(netQty);
        asset.setAvgBuyPrice(netQty.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : costBasisStrategy.calculateAverageBuyPrice(sorted));

        assetRepository.save(asset);
    }

    private Transaction persistTransaction(Asset asset,
                                           TransactionRequest request,
                                           ImportBatch importBatch,
                                           String externalId,
                                           boolean openingBalance,
                                           boolean updateCacheImmediately) {
        if (updateCacheImmediately && request.getTransactionType() == TransactionType.SELL) {
            if (request.getQuantity().compareTo(asset.getQuantityHeld()) > 0) {
                throw new InsufficientHoldingsException(
                        "Cannot sell more than current holdings. Currently held: "
                                + asset.getQuantityHeld() + ", requested to sell: " + request.getQuantity()
                );
            }
        }

        if (externalId != null) {
            if (transactionRepository.existsByAssetIdAndExternalId(asset.getId(), externalId)) {
                throw new DuplicateTransactionException("Duplicate transaction detected for externalId: " + externalId);
            }
        } else {
            boolean duplicate = transactionRepository.existsByAssetIdAndTransactionTypeAndQuantityAndPricePerUnitAndTransactionDate(
                    asset.getId(),
                    request.getTransactionType(),
                    request.getQuantity(),
                    request.getPricePerUnit(),
                    request.getTransactionDate()
            );
            if (duplicate) {
                throw new DuplicateTransactionException("Duplicate transaction submission detected with identical parameters");
            }
        }

        Transaction transaction = transactionMapper.toEntity(request, asset);
        transaction.setImportBatch(importBatch);
        transaction.setExternalId(externalId);
        transaction.setOpeningBalance(openingBalance);
        Transaction savedTransaction = transactionRepository.save(transaction);

        if (updateCacheImmediately) {
            applyToAssetCache(asset, request.getTransactionType(), request.getQuantity(), request.getPricePerUnit());
            assetRepository.save(asset);
        }

        return savedTransaction;
    }

    private void validatePositiveAmounts(TransactionRequest request) {
        if (request.getQuantity() == null || request.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Transaction quantity must be greater than zero");
        }
        if (request.getPricePerUnit() == null || request.getPricePerUnit().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Transaction price per unit must be greater than zero");
        }
    }

    private void applyToAssetCache(Asset asset,
                                   TransactionType transactionType,
                                   BigDecimal quantity,
                                   BigDecimal pricePerUnit) {
        if (transactionType == TransactionType.BUY) {
            BigDecimal oldQty = asset.getQuantityHeld();
            BigDecimal oldAvg = asset.getAvgBuyPrice();

            BigDecimal newQty = oldQty.add(quantity);
            BigDecimal totalOldCost = oldQty.multiply(oldAvg);
            BigDecimal totalNewCost = quantity.multiply(pricePerUnit);
            BigDecimal totalCost = totalOldCost.add(totalNewCost);
            BigDecimal newAvg = totalCost.divide(
                    newQty,
                    WeightedAverageCostStrategy.CACHE_SCALE,
                    WeightedAverageCostStrategy.ROUNDING
            );

            asset.setQuantityHeld(newQty);
            asset.setAvgBuyPrice(newAvg);
        } else {
            if (quantity.compareTo(asset.getQuantityHeld()) > 0) {
                throw new InsufficientHoldingsException(
                        "Cannot sell more than current holdings. Currently held: "
                                + asset.getQuantityHeld() + ", requested to sell: " + quantity
                );
            }
            BigDecimal newQty = asset.getQuantityHeld().subtract(quantity);
            asset.setQuantityHeld(newQty);
            if (newQty.compareTo(BigDecimal.ZERO) == 0) {
                asset.setAvgBuyPrice(BigDecimal.ZERO);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<TransactionResponse> getTransactionsForAsset(Long assetId, String userEmail) {
        User user = getUserByEmail(userEmail);

        // Enforce ownership
        assetRepository.findByIdAndPortfolio_User_Id(assetId, user.getId())
                .orElseThrow(() -> new AssetNotFoundException("Asset not found with id: " + assetId));

        return transactionRepository.findByAssetIdOrderByTransactionDateDesc(assetId)
                .stream()
                .map(transactionMapper::toResponse)
                .toList();
    }

    private User getUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));
    }
}
