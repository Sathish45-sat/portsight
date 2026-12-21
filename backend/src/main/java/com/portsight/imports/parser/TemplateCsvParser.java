package com.portsight.imports.parser;

import com.portsight.PortsightApplication;
import com.portsight.dto.response.ImportErrorResponse;
import com.portsight.entity.AssetType;
import com.portsight.entity.TransactionType;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class TemplateCsvParser implements BrokerCsvParser {

    public static final int MAX_ROWS = 5_000;

    private static final Set<String> BASE_REQUIRED_HEADERS = Set.of(
            "date", "assettype", "type", "quantity", "price"
    );

    private final Clock clock;

    public TemplateCsvParser() {
        this(Clock.system(PortsightApplication.IST_ZONE));
    }

    @Autowired
    public TemplateCsvParser(Clock clock) {
        this.clock = clock;
    }

    @Override
    public boolean supports(List<String> normalizedHeaders) {
        return normalizedHeaders != null
                && normalizedHeaders.containsAll(BASE_REQUIRED_HEADERS)
                && (normalizedHeaders.contains("symbol") || normalizedHeaders.contains("name"));
    }

    public static CSVFormat createCsvFormat() {
        return CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .build();
    }

    @Override
    public CsvParseResult parse(byte[] csvBytes) {
        String content = decodeStrictUtf8(csvBytes);
        return parseContent(content);
    }

    @Override
    public CsvParseResult parseContent(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("CSV file is empty");
        }
        String cleanContent = !content.isEmpty() && content.charAt(0) == '\uFEFF'
                ? content.substring(1)
                : content;

        CSVFormat format = createCsvFormat();

        List<ParsedTransactionRow> validRows = new ArrayList<>();
        List<ImportErrorResponse> errors = new ArrayList<>();
        Map<String, Integer> occurrenceCounter = new HashMap<>();

        try (CSVParser parser = format.parse(new StringReader(cleanContent))) {
            Map<String, String> headerLookup = parser.getHeaderNames().stream()
                    .collect(Collectors.toMap(
                            TemplateCsvParser::normalizeHeader,
                            h -> h,
                            (first, second) -> first
                    ));

            if (!supports(new ArrayList<>(headerLookup.keySet()))) {
                throw new IllegalArgumentException(
                        "Missing required CSV headers. Expected: date, symbol, assetType, type, quantity, price"
                );
            }

            int totalRows = 0;
            for (CSVRecord record : parser) {
                totalRows++;
                if (totalRows > MAX_ROWS) {
                    throw new IllegalArgumentException("CSV file exceeds the maximum limit of " + MAX_ROWS + " rows");
                }

                // CSVRecord.getRecordNumber() excludes header; +1 gives 1-based file line number
                int lineNumber = (int) record.getRecordNumber() + 1;
                parseRow(record, lineNumber, headerLookup, occurrenceCounter, validRows, errors);
            }

            if (totalRows == 0) {
                throw new IllegalArgumentException("CSV file contains no transaction rows");
            }

            return new CsvParseResult(totalRows, validRows, errors);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Failed to read CSV content: " + ex.getMessage(), ex);
        }
    }

    private void parseRow(CSVRecord record,
                          int lineNumber,
                          Map<String, String> headerLookup,
                          Map<String, Integer> occurrenceCounter,
                          List<ParsedTransactionRow> validRows,
                          List<ImportErrorResponse> errors) {
        try {
            String rawDate = getField(record, headerLookup, "date");
            String rawTime = headerLookup.containsKey("time") ? getField(record, headerLookup, "time") : null;
            LocalDateTime txDate = TransactionRowInputValidator.parseDate(rawDate, rawTime, true, clock);

            String assetName = headerLookup.containsKey("name")
                    ? TransactionRowInputValidator.parseOptionalAssetName(getField(record, headerLookup, "name"))
                    : null;
            String rawSymbol = headerLookup.containsKey("symbol") ? getField(record, headerLookup, "symbol") : "";
            String symbol = TransactionRowInputValidator.resolveSymbol(rawSymbol, assetName);
            AssetType assetType = TransactionRowInputValidator.parseAssetType(getField(record, headerLookup, "assettype"));
            TransactionType txType = TransactionRowInputValidator.parseTransactionType(getField(record, headerLookup, "type"));
            BigDecimal quantity = TransactionRowInputValidator.parsePositiveDecimal(
                    getField(record, headerLookup, "quantity"), "Quantity", 6);
            BigDecimal price = TransactionRowInputValidator.parsePositiveDecimal(
                    getField(record, headerLookup, "price"), "Price", 4);

            String rawExternalId = headerLookup.containsKey("externalid")
                    ? TransactionRowInputValidator.parseExternalId(getField(record, headerLookup, "externalid"))
                    : "";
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
                    lineNumber, txDate, symbol, assetName, assetType, txType, quantity, price,
                    externalId, explicitExternalId, null, false
            ));
        } catch (IllegalArgumentException ex) {
            errors.add(new ImportErrorResponse(lineNumber, ex.getMessage()));
        }
    }

    public static String decodeStrictUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("CSV file is empty");
        }
        try {
            String decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            if (!decoded.isEmpty() && decoded.charAt(0) == '\uFEFF') {
                return decoded.substring(1);
            }
            return decoded;
        } catch (CharacterCodingException ex) {
            throw new IllegalArgumentException("CSV file must be valid UTF-8 encoded text", ex);
        }
    }

    public static String normalizeHeader(String header) {
        return TransactionRowInputValidator.normalizeHeader(header);
    }

    private String getField(CSVRecord record, Map<String, String> headerLookup, String normalizedKey) {
        String actualHeader = headerLookup.get(normalizedKey);
        if (actualHeader == null || !record.isMapped(actualHeader)) {
            return "";
        }
        String val = record.get(actualHeader);
        return val == null ? "" : val.trim();
    }
}
