package com.portsight.price;

import com.portsight.PortsightApplication;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
public class AmfiMutualFundPriceProvider implements PriceProvider {

    private static final Logger log = LoggerFactory.getLogger(AmfiMutualFundPriceProvider.class);
    private static final Pattern DIGITS_ONLY = Pattern.compile("\\d+");
    private static final List<DateTimeFormatter> NAV_DATE_FORMATTERS = List.of(
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-yyyy").toFormatter(Locale.ENGLISH),
            DateTimeFormatter.ISO_LOCAL_DATE
    );

    private final PriceHttpClient httpClient;
    private final Clock clock;
    private final boolean enabled;
    private final String amfiUrl;
    private final long cacheTtlMinutes;

    private volatile CachedCatalog cachedCatalog;

    @Autowired
    public AmfiMutualFundPriceProvider(
            PriceHttpClient httpClient,
            Clock clock,
            @Value("${app.price-sync.mutual-funds.enabled:true}") boolean enabled,
            @Value("${app.price-sync.mutual-funds.amfi-url:https://www.amfiindia.com/spages/NAVAll.txt}") String amfiUrl,
            @Value("${app.price-sync.mutual-funds.cache-ttl-minutes:30}") long cacheTtlMinutes) {
        this.httpClient = httpClient;
        this.clock = clock;
        this.enabled = enabled;
        this.amfiUrl = amfiUrl;
        this.cacheTtlMinutes = cacheTtlMinutes;
    }

    @Override
    public boolean supports(AssetType assetType) {
        return assetType == AssetType.MUTUAL_FUND;
    }

    @Override
    public Map<String, PriceQuote> fetchQuotes(List<String> providerSymbols) {
        if (!enabled || providerSymbols == null || providerSymbols.isEmpty()) {
            return Map.of();
        }
        CachedCatalog catalog;
        try {
            catalog = getOrDownloadCatalog(false);
        } catch (Exception ex) {
            log.warn("Failed to download/parse AMFI NAVAll.txt from {}: {}", amfiUrl, ex.getMessage());
            return Map.of();
        }

        LocalDate todayIst = LocalDate.now(clock.withZone(PortsightApplication.IST_ZONE));
        if (catalog.latestNavDate() != null && catalog.latestNavDate().isBefore(todayIst)) {
            log.info("AMFI NAV file latest date is {} (today IST is {}); storing source NAV dates as published.",
                    catalog.latestNavDate(), todayIst);
        }

        Map<String, PriceQuote> quotes = new LinkedHashMap<>();
        for (String rawSymbol : providerSymbols) {
            if (rawSymbol == null || rawSymbol.isBlank()) {
                continue;
            }
            String key = rawSymbol.trim().toUpperCase(Locale.ROOT);
            AmfiEntry entry = catalog.bySchemeCode().get(key);
            if (entry == null) {
                entry = catalog.byIsin().get(key);
            }
            if (entry != null) {
                quotes.put(key, new PriceQuote(
                        rawSymbol.trim(),
                        entry.schemeName(),
                        entry.nav(),
                        entry.navDate().atStartOfDay(),
                        PriceSource.MUTUAL_FUND_API,
                        "INR"
                ));
            } else {
                log.debug("AMFI NAV not found for providerSymbol '{}'", rawSymbol);
            }
        }
        return quotes;
    }

    public List<SchemeSearchResult> searchSchemes(String query, int limit) {
        if (!enabled || query == null || query.isBlank()) {
            return List.of();
        }
        CachedCatalog catalog;
        try {
            catalog = getOrDownloadCatalog(false);
        } catch (Exception ex) {
            log.warn("Failed to load AMFI catalog for search: {}", ex.getMessage());
            return List.of();
        }

        String trimmed = query.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        List<String> tokens = Arrays.stream(trimmed.toLowerCase(Locale.ROOT).split("\\s+"))
                .filter(t -> !t.isEmpty())
                .toList();

        List<SchemeSearchResult> results = new ArrayList<>();
        for (AmfiEntry entry : catalog.entries()) {
            boolean codeExact = entry.schemeCode().equals(trimmed);
            boolean isinMatch = (entry.isinGrowth() != null && entry.isinGrowth().equalsIgnoreCase(upper))
                    || (entry.isinIdcw() != null && entry.isinIdcw().equalsIgnoreCase(upper));
            String lowerName = entry.schemeName().toLowerCase(Locale.ROOT);
            boolean nameMatch = tokens.stream().allMatch(lowerName::contains);

            if (codeExact || isinMatch || nameMatch) {
                results.add(new SchemeSearchResult(
                        entry.schemeCode(),
                        entry.schemeName(),
                        entry.plan(),
                        entry.option(),
                        entry.isinGrowth() != null ? entry.isinGrowth() : entry.isinIdcw(),
                        entry.nav(),
                        entry.navDate().atStartOfDay(),
                        AssetType.MUTUAL_FUND,
                        "INR"
                ));
                if (results.size() >= limit) {
                    break;
                }
            }
        }
        return results;
    }

    public Optional<PriceQuote> fetchSingleQuote(String providerSymbol) {
        if (providerSymbol == null || providerSymbol.isBlank()) {
            return Optional.empty();
        }
        Map<String, PriceQuote> quotes = fetchQuotes(List.of(providerSymbol.trim()));
        return Optional.ofNullable(quotes.get(providerSymbol.trim().toUpperCase(Locale.ROOT)));
    }

    public void invalidateCache() {
        this.cachedCatalog = null;
    }

    private synchronized CachedCatalog getOrDownloadCatalog(boolean forceRefresh) throws Exception {
        Instant now = clock.instant();
        CachedCatalog existing = this.cachedCatalog;
        if (!forceRefresh && existing != null && existing.expiresAt().isAfter(now)) {
            return existing;
        }

        PriceHttpClient.HttpResponseData response = httpClient.get(
                amfiUrl,
                Map.of("Accept", "text/plain, */*")
        );
        if (response.statusCode() < 200 || response.statusCode() >= 300 || response.body() == null) {
            if (existing != null) {
                log.warn("AMFI returned HTTP {}; falling back to cached catalog", response.statusCode());
                return existing;
            }
            throw new IllegalStateException("AMFI returned HTTP " + response.statusCode());
        }

        CachedCatalog parsed = parseNavAllText(response.body(), now.plusSeconds(cacheTtlMinutes * 60L));
        this.cachedCatalog = parsed;
        return parsed;
    }

    static CachedCatalog parseNavAllText(String content, Instant expiresAt) {
        List<AmfiEntry> entries = new ArrayList<>();
        Map<String, AmfiEntry> byCode = new HashMap<>();
        Map<String, AmfiEntry> byIsin = new HashMap<>();
        LocalDate latestDate = null;

        String[] lines = content.split("\\r?\\n");
        for (String rawLine : lines) {
            if (rawLine == null || rawLine.isBlank()) {
                continue;
            }
            String[] cols = rawLine.split(";", -1);
            if (cols.length < 6) {
                continue;
            }

            String schemeCode = cols[0].trim();
            if (!DIGITS_ONLY.matcher(schemeCode).matches()) {
                continue; // Header or category line
            }

            String isinGrowth = normalizeOptionalToken(cols[1]);
            String isinIdcw = normalizeOptionalToken(cols[2]);
            String schemeName = cols[3].trim();
            if (schemeName.isEmpty()) {
                continue;
            }

            BigDecimal nav = parsePositiveNav(cols[4]);
            LocalDate navDate = parseNavDate(cols[5]);
            if (nav == null || navDate == null) {
                continue;
            }

            if (latestDate == null || navDate.isAfter(latestDate)) {
                latestDate = navDate;
            }

            AmfiEntry entry = new AmfiEntry(
                    schemeCode,
                    isinGrowth,
                    isinIdcw,
                    schemeName,
                    detectPlan(schemeName),
                    detectOption(schemeName),
                    nav,
                    navDate
            );
            entries.add(entry);
            byCode.put(schemeCode, entry);
            if (isinGrowth != null) {
                byIsin.putIfAbsent(isinGrowth.toUpperCase(Locale.ROOT), entry);
            }
            if (isinIdcw != null) {
                byIsin.putIfAbsent(isinIdcw.toUpperCase(Locale.ROOT), entry);
            }
        }

        return new CachedCatalog(entries, byCode, byIsin, latestDate, expiresAt);
    }

    private static String normalizeOptionalToken(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return (trimmed.isEmpty() || "-".equals(trimmed) || "N.A.".equalsIgnoreCase(trimmed)) ? null : trimmed;
    }

    private static BigDecimal parsePositiveNav(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim().replace(",", "");
        if (trimmed.isEmpty() || "N.A.".equalsIgnoreCase(trimmed) || "-".equals(trimmed)) {
            return null;
        }
        try {
            BigDecimal val = new BigDecimal(trimmed);
            return val.compareTo(BigDecimal.ZERO) > 0 ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static LocalDate parseNavDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        for (DateTimeFormatter fmt : NAV_DATE_FORMATTERS) {
            try {
                return LocalDate.parse(trimmed, fmt);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private static String detectPlan(String schemeName) {
        String lower = schemeName.toLowerCase(Locale.ROOT);
        if (lower.contains("direct")) return "Direct";
        if (lower.contains("regular")) return "Regular";
        return "Standard";
    }

    private static String detectOption(String schemeName) {
        String lower = schemeName.toLowerCase(Locale.ROOT);
        if (lower.contains("growth")) return "Growth";
        if (lower.contains("idcw") || lower.contains("dividend")) return "IDCW";
        return "Other";
    }

    record AmfiEntry(
            String schemeCode,
            String isinGrowth,
            String isinIdcw,
            String schemeName,
            String plan,
            String option,
            BigDecimal nav,
            LocalDate navDate
    ) {
    }

    record CachedCatalog(
            List<AmfiEntry> entries,
            Map<String, AmfiEntry> bySchemeCode,
            Map<String, AmfiEntry> byIsin,
            LocalDate latestNavDate,
            Instant expiresAt
    ) {
    }
}
