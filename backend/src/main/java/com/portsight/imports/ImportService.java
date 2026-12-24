package com.portsight.imports;

import com.portsight.PortsightApplication;
import com.portsight.dto.request.QuickHoldingRowRequest;
import com.portsight.dto.request.QuickHoldingsImportRequest;
import com.portsight.dto.request.StructuredImportRequest;
import com.portsight.dto.request.StructuredTransactionRowRequest;
import com.portsight.dto.request.TransactionRequest;
import com.portsight.dto.response.ImportBatchResponse;
import com.portsight.dto.response.ImportErrorResponse;
import com.portsight.dto.response.ImportPreviewResponse;
import com.portsight.dto.response.ImportPreviewRowResponse;
import com.portsight.dto.response.ImportSkippedRowResponse;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.ImportBatch;
import com.portsight.entity.Portfolio;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import com.portsight.entity.Transaction;
import com.portsight.entity.TransactionType;
import com.portsight.entity.User;
import com.portsight.exception.CsvImportValidationException;
import com.portsight.exception.PortfolioNotOwnedException;
import com.portsight.imports.parser.BrokerCsvParser;
import com.portsight.imports.parser.CsvParseResult;
import com.portsight.imports.parser.ParsedTransactionRow;
import com.portsight.imports.parser.TemplateCsvParser;
import com.portsight.imports.parser.TransactionRowInputValidator;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.ImportBatchRepository;
import com.portsight.repository.PortfolioRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import com.portsight.service.TransactionService;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ImportService {

    public static final long MAX_FILE_SIZE_BYTES = 5L * 1024 * 1024;
    private static final DateTimeFormatter OPENING_DATE_FORMATTER =
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final List<BrokerCsvParser> parsers;
    private final PortfolioRepository portfolioRepository;
    private final AssetRepository assetRepository;
    private final TransactionRepository transactionRepository;
    private final ImportBatchRepository importBatchRepository;
    private final UserRepository userRepository;
    private final TransactionService transactionService;
    private final Clock clock;

    public ImportService(List<BrokerCsvParser> parsers,
                         PortfolioRepository portfolioRepository,
                         AssetRepository assetRepository,
                         TransactionRepository transactionRepository,
                         ImportBatchRepository importBatchRepository,
                         UserRepository userRepository,
                         TransactionService transactionService,
                         Clock clock) {
        this.parsers = parsers;
        this.portfolioRepository = portfolioRepository;
        this.assetRepository = assetRepository;
        this.transactionRepository = transactionRepository;
        this.importBatchRepository = importBatchRepository;
        this.userRepository = userRepository;
        this.transactionService = transactionService;
        this.clock = clock;
    }

    @Transactional
    public ImportPreviewResponse importCsv(Long portfolioId, String userEmail, MultipartFile file, boolean dryRun) {
        User user = getUserByEmail(userEmail);
        Portfolio portfolio = getOwnedPortfolio(portfolioId, user.getId());

        validateFileMetadata(file);
        byte[] bytes = readBytes(file);
        String fileName = sanitizeSourceName(file.getOriginalFilename(), "import.csv");

        String content = TemplateCsvParser.decodeStrictUtf8(bytes);
        BrokerCsvParser parser = selectParser(content);
        CsvParseResult parsed = parser.parseContent(content);

        return processImport(portfolio, fileName, parsed, dryRun, false);
    }

    @Transactional
    public ImportPreviewResponse importStructuredRows(Long portfolioId,
                                                      String userEmail,
                                                      StructuredImportRequest request,
                                                      boolean dryRun) {
        User user = getUserByEmail(userEmail);
        Portfolio portfolio = getOwnedPortfolio(portfolioId, user.getId());

        List<StructuredTransactionRowRequest> rawRows = request != null ? request.getRows() : null;
        if (rawRows == null || rawRows.isEmpty()) {
            throw new IllegalArgumentException("At least one transaction row is required");
        }
        if (rawRows.size() > TemplateCsvParser.MAX_ROWS) {
            throw new IllegalArgumentException(
                    "Import exceeds the maximum limit of " + TemplateCsvParser.MAX_ROWS + " rows"
            );
        }

        boolean dayFirst = request.getDayFirst() == null || request.getDayFirst();
        String sourceName = sanitizeSourceName(request.getFileName(), "Grid Import");
        List<ParsedTransactionRow> validRows = new ArrayList<>();
        List<ImportErrorResponse> errors = new ArrayList<>();
        Map<String, Integer> occurrenceCounter = new HashMap<>();

        for (int i = 0; i < rawRows.size(); i++) {
            StructuredTransactionRowRequest row = rawRows.get(i);
            int rowNumber = (row != null && row.getRowNumber() != null && row.getRowNumber() > 0)
                    ? row.getRowNumber()
                    : (i + 1);
            if (row == null) {
                errors.add(new ImportErrorResponse(rowNumber, "Row is empty"));
                continue;
            }
            try {
                LocalDateTime txDate = TransactionRowInputValidator.parseDate(
                        row.getDate(), row.getTime(), dayFirst, clock);
                String assetName = TransactionRowInputValidator.parseOptionalAssetName(row.getName());
                String symbol = TransactionRowInputValidator.resolveSymbol(row.getSymbol(), assetName);
                AssetType assetType = TransactionRowInputValidator.parseAssetType(row.getAssetType());
                TransactionType txType = TransactionRowInputValidator.parseTransactionType(row.getType());
                BigDecimal quantity = TransactionRowInputValidator.parsePositiveDecimal(row.getQuantity(), "Quantity", 6);
                BigDecimal price = TransactionRowInputValidator.parsePositiveDecimal(row.getPrice(), "Price", 4);

                String rawExternalId = TransactionRowInputValidator.parseExternalId(row.getExternalId());
                boolean explicitExternalId = !rawExternalId.isEmpty();
                String externalId;
                if (explicitExternalId) {
                    externalId = rawExternalId;
                } else {
                    String key = TransactionRowInputValidator.canonicalRowKey(
                            symbol, assetType, txType, quantity, price, txDate);
                    int occurrence = occurrenceCounter.merge(key, 1, Integer::sum);
                    externalId = TransactionRowInputValidator.hashOccurrence(key, occurrence);
                }

                validRows.add(new ParsedTransactionRow(
                        rowNumber, txDate, symbol, assetName, assetType, txType,
                        quantity, price, externalId, explicitExternalId, null, false
                ));
            } catch (IllegalArgumentException ex) {
                errors.add(new ImportErrorResponse(rowNumber, ex.getMessage()));
            }
        }

        return processImport(portfolio, sourceName, new CsvParseResult(rawRows.size(), validRows, errors), dryRun, false);
    }

    @Transactional
    public ImportPreviewResponse importQuickHoldings(Long portfolioId,
                                                     String userEmail,
                                                     QuickHoldingsImportRequest request,
                                                     boolean dryRun) {
        User user = getUserByEmail(userEmail);
        Portfolio portfolio = getOwnedPortfolio(portfolioId, user.getId());

        List<QuickHoldingRowRequest> rawHoldings = request != null ? request.getHoldings() : null;
        if (rawHoldings == null || rawHoldings.isEmpty()) {
            throw new IllegalArgumentException("At least one holding is required");
        }
        if (rawHoldings.size() > TemplateCsvParser.MAX_ROWS) {
            throw new IllegalArgumentException(
                    "Import exceeds the maximum limit of " + TemplateCsvParser.MAX_ROWS + " holdings"
            );
        }

        boolean dayFirst = request.getDayFirst() == null || request.getDayFirst();
        String sourceName = sanitizeSourceName(request.getSourceLabel(), "Quick Holdings Setup");
        List<ParsedTransactionRow> validRows = new ArrayList<>();
        List<ImportErrorResponse> errors = new ArrayList<>();
        Set<String> seenSymbols = new HashSet<>();

        LocalDate todayIst = LocalDate.now(clock.withZone(PortsightApplication.IST_ZONE));

        for (int i = 0; i < rawHoldings.size(); i++) {
            QuickHoldingRowRequest item = rawHoldings.get(i);
            int rowNumber = (item != null && item.getRowNumber() != null && item.getRowNumber() > 0)
                    ? item.getRowNumber()
                    : (i + 1);
            if (item == null) {
                errors.add(new ImportErrorResponse(rowNumber, "Holding row is empty"));
                continue;
            }
            try {
                String assetName = TransactionRowInputValidator.parseOptionalAssetName(item.getName());
                String symbol = TransactionRowInputValidator.resolveSymbol(item.getSymbol(), assetName);
                if (!seenSymbols.add(symbol)) {
                    throw new IllegalArgumentException("Duplicate symbol " + symbol + " in Quick Holdings list");
                }
                AssetType assetType = TransactionRowInputValidator.parseAssetType(item.getAssetType());
                BigDecimal quantity = TransactionRowInputValidator.parsePositiveDecimal(
                        item.getQuantity(), "Quantity", 6);
                BigDecimal avgBuyPrice = TransactionRowInputValidator.parsePositiveDecimal(
                        item.getAvgBuyPrice(), "Avg buy price", 4);
                BigDecimal currentPrice = (item.getCurrentPrice() != null && !item.getCurrentPrice().isBlank())
                        ? TransactionRowInputValidator.parseNonNegativeDecimal(item.getCurrentPrice(), "Current price", 4)
                        : BigDecimal.ZERO;
                LocalDateTime asOfDate = (item.getAsOfDate() != null && !item.getAsOfDate().isBlank())
                        ? TransactionRowInputValidator.parseDate(item.getAsOfDate(), null, dayFirst, clock)
                        : todayIst.atStartOfDay();

                String key = TransactionRowInputValidator.canonicalRowKey(
                        symbol, assetType, TransactionType.BUY, quantity, avgBuyPrice, asOfDate);
                String externalId = TransactionRowInputValidator.hashOccurrence(key, 1);

                validRows.add(new ParsedTransactionRow(
                        rowNumber, asOfDate, symbol, assetName, assetType, TransactionType.BUY,
                        quantity, avgBuyPrice, externalId, false, currentPrice, true
                ));
            } catch (IllegalArgumentException ex) {
                errors.add(new ImportErrorResponse(rowNumber, ex.getMessage()));
            }
        }

        return processImport(portfolio, sourceName, new CsvParseResult(rawHoldings.size(), validRows, errors), dryRun, true);
    }

    private ImportPreviewResponse processImport(Portfolio portfolio,
                                                String fileName,
                                                CsvParseResult parsed,
                                                boolean dryRun,
                                                boolean rejectExistingTransactions) {
        Long portfolioId = portfolio.getId();
        List<ImportErrorResponse> errors = new ArrayList<>(parsed.errors());
        List<ImportSkippedRowResponse> skippedRows = new ArrayList<>();
        List<ParsedTransactionRow> validCandidateRows = new ArrayList<>();

        Map<String, Asset> existingAssetsBySymbol = assetRepository.findByPortfolioId(portfolioId)
                .stream()
                .collect(Collectors.toMap(a -> a.getSymbol().toUpperCase(Locale.ROOT), a -> a));

        Map<Long, List<Transaction>> existingTxByAssetId = transactionRepository.findByAssetPortfolioId(portfolioId)
                .stream()
                .collect(Collectors.groupingBy(tx -> tx.getAsset().getId()));

        Set<String> seenExternalIdsInFile = new HashSet<>();
        Map<String, AssetType> plannedAssetTypes = new HashMap<>();

        for (ParsedTransactionRow row : parsed.rows()) {
            Asset existingAsset = existingAssetsBySymbol.get(row.symbol());
            if (existingAsset != null && existingAsset.getAssetType() != row.assetType()) {
                errors.add(new ImportErrorResponse(
                        row.lineNumber(),
                        "Symbol " + row.symbol() + " already exists in portfolio as " + existingAsset.getAssetType()
                ));
                continue;
            }

            List<Transaction> existingTxs = existingAsset != null
                    ? existingTxByAssetId.getOrDefault(existingAsset.getId(), List.of())
                    : List.of();

            if (rejectExistingTransactions && !existingTxs.isEmpty()) {
                errors.add(new ImportErrorResponse(
                        row.lineNumber(),
                        row.symbol() + " already has existing transactions. Use Transaction Import or Add Transaction instead."
                ));
                continue;
            }

            if (!rejectExistingTransactions) {
                Optional<LocalDateTime> openingDateOpt = existingTxs.stream()
                        .filter(Transaction::isOpeningBalance)
                        .map(Transaction::getTransactionDate)
                        .max(Comparator.naturalOrder());

                if (openingDateOpt.isPresent() && !row.transactionDate().isAfter(openingDateOpt.get())) {
                    String formattedOpeningDate = openingDateOpt.get().format(OPENING_DATE_FORMATTER);
                    errors.add(new ImportErrorResponse(
                            row.lineNumber(),
                            row.symbol() + " was set up with opening holdings as of "
                                    + formattedOpeningDate + ". Import only trades after that date."
                    ));
                    continue;
                }
            }

            AssetType previousPlannedType = plannedAssetTypes.putIfAbsent(row.symbol(), row.assetType());
            if (previousPlannedType != null && previousPlannedType != row.assetType()) {
                errors.add(new ImportErrorResponse(
                        row.lineNumber(),
                        "Conflicting assetType for " + row.symbol() + " (expected " + previousPlannedType + ")"
                ));
                continue;
            }

            String inFileExtKey = row.symbol() + "|" + row.externalId();
            if (!seenExternalIdsInFile.add(inFileExtKey)) {
                errors.add(new ImportErrorResponse(
                        row.lineNumber(),
                        "Duplicate trade ID '" + row.externalId() + "' within import for " + row.symbol()
                ));
                continue;
            }

            if (existingAsset != null) {
                Transaction matchedByExtId = existingTxs.stream()
                        .filter(tx -> row.externalId().equals(tx.getExternalId()))
                        .findFirst()
                        .orElse(null);

                if (matchedByExtId != null) {
                    boolean sameContent = matchedByExtId.getTransactionType() == row.transactionType()
                            && matchedByExtId.getQuantity().compareTo(row.quantity()) == 0
                            && matchedByExtId.getPricePerUnit().compareTo(row.pricePerUnit()) == 0
                            && matchedByExtId.getTransactionDate().equals(row.transactionDate());

                    if (sameContent) {
                        skippedRows.add(ImportSkippedRowResponse.builder()
                                .lineNumber(row.lineNumber())
                                .transactionDate(row.transactionDate())
                                .symbol(row.symbol())
                                .transactionType(row.transactionType())
                                .quantity(row.quantity())
                                .pricePerUnit(row.pricePerUnit())
                                .externalId(row.externalId())
                                .reason("Already imported")
                                .build());
                    } else {
                        errors.add(new ImportErrorResponse(
                                row.lineNumber(),
                                "Conflict: trade ID '" + row.externalId() + "' already exists for "
                                        + row.symbol() + " with different quantity, price, type, or date"
                        ));
                    }
                    continue;
                }
            }

            validCandidateRows.add(row);
        }

        // Detect newest-first exports (first row date after last row date) and reverse tie order on equal timestamps
        boolean descendingFile = isDescendingFile(validCandidateRows);
        List<ParsedTransactionRow> sortedRows = validCandidateRows.stream()
                .sorted(Comparator.comparing(ParsedTransactionRow::transactionDate)
                        .thenComparingInt(row -> descendingFile ? -row.lineNumber() : row.lineNumber()))
                .toList();

        simulateHoldingsPerAsset(sortedRows, descendingFile, existingAssetsBySymbol, existingTxByAssetId, errors);

        errors.sort(Comparator.comparingInt(ImportErrorResponse::getLineNumber));

        Set<Integer> erroredLines = errors.stream()
                .map(ImportErrorResponse::getLineNumber)
                .collect(Collectors.toSet());

        List<ParsedTransactionRow> survivingRows = sortedRows.stream()
                .filter(row -> !erroredLines.contains(row.lineNumber()))
                .toList();

        List<String> newAssets = survivingRows.stream()
                .map(ParsedTransactionRow::symbol)
                .filter(sym -> !existingAssetsBySymbol.containsKey(sym))
                .distinct()
                .sorted()
                .toList();

        List<ImportPreviewRowResponse> previewRows = survivingRows.stream()
                .map(row -> ImportPreviewRowResponse.builder()
                        .lineNumber(row.lineNumber())
                        .transactionDate(row.transactionDate())
                        .symbol(row.symbol())
                        .assetName(row.assetName() != null ? row.assetName() : row.symbol())
                        .assetType(row.assetType())
                        .transactionType(row.transactionType())
                        .quantity(row.quantity())
                        .pricePerUnit(row.pricePerUnit())
                        .externalId(row.externalId())
                        .newAsset(!existingAssetsBySymbol.containsKey(row.symbol()))
                        .build())
                .toList();

        if (dryRun) {
            return ImportPreviewResponse.builder()
                    .fileName(fileName)
                    .totalRows(parsed.totalRows())
                    .validRows(survivingRows.size())
                    .skippedCount(skippedRows.size())
                    .errorCount(errors.size())
                    .newAssets(newAssets)
                    .previewRows(previewRows)
                    .skippedRows(skippedRows)
                    .errors(errors)
                    .committed(false)
                    .importBatchId(null)
                    .rowsImported(null)
                    .rowsSkipped(skippedRows.size())
                    .rowsErrored(errors.size())
                    .build();
        }

        if (!errors.isEmpty()) {
            throw new CsvImportValidationException(
                    "Import failed validation with " + errors.size() + " error(s). Resolve errors and retry.",
                    errors
            );
        }

        ImportBatch batch = importBatchRepository.save(ImportBatch.builder()
                .portfolio(portfolio)
                .fileName(fileName)
                .rowsTotal(parsed.totalRows())
                .rowsImported(survivingRows.size())
                .rowsSkipped(skippedRows.size())
                .rowsErrored(0)
                .build());

        Map<String, Asset> assetsBySymbol = new HashMap<>(existingAssetsBySymbol);
        Set<Asset> affectedAssets = new LinkedHashSet<>();

        LocalDateTime nowIst = LocalDateTime.now(clock.withZone(PortsightApplication.IST_ZONE));

        for (ParsedTransactionRow row : survivingRows) {
            Asset asset = assetsBySymbol.get(row.symbol());
            boolean hasPositivePrice = row.currentPrice() != null && row.currentPrice().compareTo(BigDecimal.ZERO) > 0;
            if (asset == null) {
                asset = assetRepository.save(Asset.builder()
                        .portfolio(portfolio)
                        .symbol(row.symbol())
                        .name(row.assetName() != null ? row.assetName() : row.symbol())
                        .assetType(row.assetType())
                        .currentPrice(row.currentPrice() != null ? row.currentPrice() : BigDecimal.ZERO)
                        .avgBuyPrice(BigDecimal.ZERO)
                        .quantityHeld(BigDecimal.ZERO)
                        .priceMode(PriceMode.MANUAL)
                        .priceSource(PriceSource.MANUAL)
                        .priceUpdatedAt(hasPositivePrice ? nowIst : null)
                        .build());
                assetsBySymbol.put(row.symbol(), asset);
            } else if (rejectExistingTransactions) {
                boolean updated = false;
                if (row.assetName() != null) {
                    asset.setName(row.assetName());
                    updated = true;
                }
                if (hasPositivePrice) {
                    asset.setCurrentPrice(row.currentPrice());
                    asset.setPriceMode(PriceMode.MANUAL);
                    asset.setPriceSource(PriceSource.MANUAL);
                    asset.setPriceUpdatedAt(nowIst);
                    updated = true;
                }
                if (updated) {
                    asset = assetRepository.save(asset);
                }
            }

            TransactionRequest txReq = TransactionRequest.builder()
                    .transactionType(row.transactionType())
                    .quantity(row.quantity())
                    .pricePerUnit(row.pricePerUnit())
                    .transactionDate(row.transactionDate())
                    .build();

            transactionService.recordImportedTransaction(
                    asset, txReq, batch, row.externalId(), row.openingBalance(), false
            );
            affectedAssets.add(asset);
        }

        for (Asset asset : affectedAssets) {
            transactionService.recalculateAssetHoldings(asset);
        }

        return ImportPreviewResponse.builder()
                .fileName(fileName)
                .totalRows(parsed.totalRows())
                .validRows(survivingRows.size())
                .skippedCount(skippedRows.size())
                .errorCount(0)
                .newAssets(newAssets)
                .previewRows(previewRows)
                .skippedRows(skippedRows)
                .errors(List.of())
                .committed(true)
                .importBatchId(batch.getId())
                .rowsImported(survivingRows.size())
                .rowsSkipped(skippedRows.size())
                .rowsErrored(0)
                .build();
    }

    @Transactional(readOnly = true)
    public List<ImportBatchResponse> getImportBatches(Long portfolioId, String userEmail) {
        User user = getUserByEmail(userEmail);
        getOwnedPortfolio(portfolioId, user.getId());

        return importBatchRepository.findByPortfolioIdOrderByCreatedAtDesc(portfolioId)
                .stream()
                .map(batch -> ImportBatchResponse.builder()
                        .id(batch.getId())
                        .fileName(batch.getFileName())
                        .rowsTotal(batch.getRowsTotal())
                        .rowsImported(batch.getRowsImported())
                        .rowsSkipped(batch.getRowsSkipped() != null ? batch.getRowsSkipped() : 0)
                        .rowsErrored(batch.getRowsErrored() != null ? batch.getRowsErrored() : 0)
                        .createdAt(batch.getCreatedAt())
                        .build())
                .toList();
    }

    private boolean isDescendingFile(List<ParsedTransactionRow> rows) {
        if (rows.size() < 2) {
            return false;
        }
        LocalDate firstDate = rows.get(0).transactionDate().toLocalDate();
        LocalDate lastDate = rows.get(rows.size() - 1).transactionDate().toLocalDate();
        return firstDate.isAfter(lastDate);
    }

    private void simulateHoldingsPerAsset(List<ParsedTransactionRow> sortedRows,
                                          boolean descendingFile,
                                          Map<String, Asset> existingAssetsBySymbol,
                                          Map<Long, List<Transaction>> existingTxByAssetId,
                                          List<ImportErrorResponse> errors) {
        Map<String, List<ParsedTransactionRow>> rowsBySymbol = sortedRows.stream()
                .collect(Collectors.groupingBy(ParsedTransactionRow::symbol));

        for (Map.Entry<String, List<ParsedTransactionRow>> entry : rowsBySymbol.entrySet()) {
            String symbol = entry.getKey();
            List<SimEvent> timeline = new ArrayList<>();

            Asset existingAsset = existingAssetsBySymbol.get(symbol);
            if (existingAsset != null) {
                for (Transaction tx : existingTxByAssetId.getOrDefault(existingAsset.getId(), List.of())) {
                    timeline.add(new SimEvent(
                            -1,
                            Integer.MIN_VALUE,
                            tx.getId() != null ? tx.getId() : 0L,
                            tx.getTransactionDate(),
                            tx.getTransactionType(),
                            tx.getQuantity()
                    ));
                }
            }

            for (ParsedTransactionRow row : entry.getValue()) {
                int tieBreaker = descendingFile ? -row.lineNumber() : row.lineNumber();
                timeline.add(new SimEvent(
                        row.lineNumber(),
                        tieBreaker,
                        Long.MAX_VALUE,
                        row.transactionDate(),
                        row.transactionType(),
                        row.quantity()
                ));
            }

            timeline.sort(Comparator.comparing(SimEvent::date)
                    .thenComparingInt(SimEvent::tieBreaker)
                    .thenComparingLong(SimEvent::dbId));

            BigDecimal runningQty = BigDecimal.ZERO;
            int lastCsvSellLine = -1;

            for (SimEvent event : timeline) {
                if (event.type() == TransactionType.BUY) {
                    runningQty = runningQty.add(event.quantity());
                } else {
                    if (event.lineNumber() > 0) {
                        lastCsvSellLine = event.lineNumber();
                    }
                    if (event.quantity().compareTo(runningQty) > 0) {
                        int reportLine = event.lineNumber() > 0 ? event.lineNumber() : lastCsvSellLine;
                        if (reportLine > 0) {
                            errors.add(new ImportErrorResponse(
                                    reportLine,
                                    "Oversell for " + symbol + ": available "
                                            + runningQty.stripTrailingZeros().toPlainString()
                                            + ", requested SELL "
                                            + event.quantity().stripTrailingZeros().toPlainString()
                            ));
                        }
                    } else {
                        runningQty = runningQty.subtract(event.quantity());
                    }
                }
            }
        }
    }

    private BrokerCsvParser selectParser(String content) {
        CSVFormat headerFormat = TemplateCsvParser.createCsvFormat();

        try (CSVParser csvParser = headerFormat.parse(new StringReader(content))) {
            List<String> normalizedHeaders = csvParser.getHeaderNames().stream()
                    .map(TemplateCsvParser::normalizeHeader)
                    .toList();

            return parsers.stream()
                    .filter(p -> p.supports(normalizedHeaders))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Unsupported CSV header format. Expected columns: date, symbol, assetType, type, quantity, price"
                    ));
        } catch (IOException ex) {
            throw new IllegalArgumentException("Failed to read CSV headers: " + ex.getMessage(), ex);
        }
    }

    private void validateFileMetadata(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("CSV file is required and cannot be empty");
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new IllegalArgumentException("Only .csv files are supported");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("CSV file exceeds the 5 MB maximum limit");
        }
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Unable to read uploaded CSV file", ex);
        }
    }

    private String sanitizeSourceName(String originalFilename, String fallback) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return fallback;
        }
        String base = originalFilename.trim().replace("\\", "/");
        int lastSlash = base.lastIndexOf('/');
        String fileOnly = lastSlash >= 0 ? base.substring(lastSlash + 1) : base;
        return fileOnly.length() > 255 ? fileOnly.substring(0, 255) : fileOnly;
    }

    private User getUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));
    }

    private Portfolio getOwnedPortfolio(Long portfolioId, Long userId) {
        return portfolioRepository.findByIdAndUserId(portfolioId, userId)
                .orElseThrow(() -> new PortfolioNotOwnedException("Portfolio not found with id: " + portfolioId));
    }

    private record SimEvent(int lineNumber, int tieBreaker, long dbId, LocalDateTime date, TransactionType type, BigDecimal quantity) {
    }
}
