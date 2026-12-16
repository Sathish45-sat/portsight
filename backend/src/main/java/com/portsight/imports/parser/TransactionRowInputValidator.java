package com.portsight.imports.parser;

import com.portsight.entity.AssetType;
import com.portsight.entity.TransactionType;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shared validation and canonicalization helpers for CSV, structured JSON grid,
 * and Quick Holdings imports.
 */
public final class TransactionRowInputValidator {

    private static final Map<String, String> HEADER_ALIASES = Map.ofEntries(
            Map.entry("date", "date"),
            Map.entry("tradedate", "date"),
            Map.entry("transactiondate", "date"),
            Map.entry("txdate", "date"),
            Map.entry("orderexecutiontime", "date"),

            Map.entry("symbol", "symbol"),
            Map.entry("tradingsymbol", "symbol"),
            Map.entry("ticker", "symbol"),
            Map.entry("scrip", "symbol"),
            Map.entry("isin", "symbol"),

            Map.entry("name", "name"),
            Map.entry("assetname", "name"),
            Map.entry("companyname", "name"),
            Map.entry("securityname", "name"),
            Map.entry("instrumentname", "name"),
            Map.entry("schemename", "name"),
            Map.entry("scheme", "name"),
            Map.entry("fundname", "name"),

            Map.entry("assettype", "assettype"),
            Map.entry("instrumenttype", "assettype"),
            Map.entry("segment", "assettype"),

            Map.entry("type", "type"),
            Map.entry("transactiontype", "type"),
            Map.entry("tradetype", "type"),
            Map.entry("txtype", "type"),
            Map.entry("side", "type"),
            Map.entry("buysell", "type"),

            Map.entry("quantity", "quantity"),
            Map.entry("qty", "quantity"),
            Map.entry("units", "quantity"),
            Map.entry("shares", "quantity"),

            Map.entry("price", "price"),
            Map.entry("priceperunit", "price"),
            Map.entry("avgprice", "price"),
            Map.entry("averageprice", "price"),
            Map.entry("rate", "price"),
            Map.entry("nav", "price"),
            Map.entry("tradeprice", "price"),

            Map.entry("externalid", "externalid"),
            Map.entry("tradeid", "externalid"),
            Map.entry("orderid", "externalid"),
            Map.entry("referenceid", "externalid")
    );

    private static final List<DateTimeFormatter> DATE_TIME_FORMATTERS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
    );

    private static final List<DateTimeFormatter> DATE_ONLY_FORMATTERS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-yyyy").toFormatter(Locale.ENGLISH)
    );

    private TransactionRowInputValidator() {
    }

    public static String normalizeHeader(String header) {
        if (header == null) {
            return "";
        }
        String cleaned = header.trim();
        if (!cleaned.isEmpty() && cleaned.charAt(0) == '\uFEFF') {
            cleaned = cleaned.substring(1);
        }
        String stripped = cleaned.replace("_", "").replace("-", "").replace(" ", "").toLowerCase(Locale.ROOT);
        return HEADER_ALIASES.getOrDefault(stripped, stripped);
    }

    public static LocalDateTime parseDate(String raw, boolean allowFutureCheck) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Date is required");
        }
        LocalDateTime parsed = null;
        for (DateTimeFormatter fmt : DATE_TIME_FORMATTERS) {
            try {
                parsed = LocalDateTime.parse(trimmed, fmt);
                break;
            } catch (DateTimeParseException ignored) {
            }
        }
        if (parsed == null) {
            for (DateTimeFormatter fmt : DATE_ONLY_FORMATTERS) {
                try {
                    parsed = LocalDate.parse(trimmed, fmt).atStartOfDay();
                    break;
                } catch (DateTimeParseException ignored) {
                }
            }
        }
        if (parsed == null) {
            throw new IllegalArgumentException(
                    "Invalid date '" + trimmed + "' (expected yyyy-MM-dd, dd-MM-yyyy, or yyyy-MM-ddTHH:mm:ss)"
            );
        }
        if (allowFutureCheck && parsed.isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("Transaction date cannot be in the future");
        }
        return parsed;
    }

    public static String resolveSymbol(String rawSymbol, String assetName) {
        String trimmedSymbol = rawSymbol == null ? "" : rawSymbol.trim().toUpperCase(Locale.ROOT);
        if (!trimmedSymbol.isEmpty()) {
            if (trimmedSymbol.length() > 20) {
                throw new IllegalArgumentException("Symbol must be 1–20 characters");
            }
            return trimmedSymbol;
        }
        String trimmedName = assetName == null ? "" : assetName.trim();
        if (trimmedName.isEmpty()) {
            throw new IllegalArgumentException("Symbol or Asset Name is required");
        }
        return deriveSymbolFromName(trimmedName);
    }

    private static String deriveSymbolFromName(String name) {
        String upperAlphaNum = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        String prefix = upperAlphaNum.length() > 13
                ? upperAlphaNum.substring(0, 13)
                : (upperAlphaNum.isEmpty() ? "ASSET" : upperAlphaNum);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(name.trim().toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            String shortHex = HexFormat.of().formatHex(hash).substring(0, 6).toUpperCase(Locale.ROOT);
            return prefix + "_" + shortHex;
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public static String parseOptionalAssetName(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > 100) {
            throw new IllegalArgumentException("Asset name must not exceed 100 characters");
        }
        return trimmed;
    }

    public static AssetType parseAssetType(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("assetType is required (STOCK or MUTUAL_FUND)");
        }
        String normalized = trimmed.toUpperCase(Locale.ROOT).replace("-", "_").replace(" ", "_");
        return switch (normalized) {
            case "STOCK", "STOCKS", "EQ", "EQUITY", "NSE", "BSE" -> AssetType.STOCK;
            case "MUTUAL_FUND", "MUTUALFUND", "MF", "FUND" -> AssetType.MUTUAL_FUND;
            default -> throw new IllegalArgumentException(
                    "Invalid assetType '" + trimmed + "' (expected STOCK or MUTUAL_FUND)"
            );
        };
    }

    public static TransactionType parseTransactionType(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("type is required (BUY or SELL)");
        }
        String normalized = trimmed.toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "BUY", "B", "PURCHASE" -> TransactionType.BUY;
            case "SELL", "S", "REDEEM", "REDEMPTION" -> TransactionType.SELL;
            default -> throw new IllegalArgumentException(
                    "Invalid transaction type '" + trimmed + "' (expected BUY or SELL)"
            );
        };
    }

    public static BigDecimal parsePositiveDecimal(String raw, String fieldName, int maxScale) {
        return parseDecimal(raw, fieldName, maxScale, false);
    }

    public static BigDecimal parseNonNegativeDecimal(String raw, String fieldName, int maxScale) {
        return parseDecimal(raw, fieldName, maxScale, true);
    }

    private static BigDecimal parseDecimal(String raw, String fieldName, int maxScale, boolean allowZero) {
        String cleaned = cleanNumericInput(raw);
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        BigDecimal value;
        try {
            value = new BigDecimal(cleaned);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(fieldName + " '" + raw.trim() + "' is not a valid number");
        }
        int cmp = value.compareTo(BigDecimal.ZERO);
        if (allowZero ? cmp < 0 : cmp <= 0) {
            throw new IllegalArgumentException(
                    allowZero ? fieldName + " cannot be negative" : fieldName + " must be greater than zero"
            );
        }
        if (value.stripTrailingZeros().scale() > maxScale) {
            throw new IllegalArgumentException(
                    fieldName + " exceeds maximum precision of " + maxScale + " decimal places"
            );
        }
        return value;
    }

    public static String parseExternalId(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 128) {
            throw new IllegalArgumentException("externalId must not exceed 128 characters");
        }
        return trimmed;
    }

    public static String hashRow(String symbol,
                                 AssetType assetType,
                                 TransactionType txType,
                                 BigDecimal quantity,
                                 BigDecimal price,
                                 LocalDateTime txDate) {
        String canonical = String.join("|",
                symbol,
                assetType.name(),
                txType.name(),
                quantity.stripTrailingZeros().toPlainString(),
                price.stripTrailingZeros().toPlainString(),
                txDate.toString()
        );
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String cleanNumericInput(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim()
                .replace("₹", "")
                .replace("$", "")
                .replace(",", "")
                .replace(" ", "");
    }
}
