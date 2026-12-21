package com.portsight.imports.parser;

import com.portsight.entity.AssetType;
import com.portsight.entity.TransactionType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class TemplateCsvParserTest {

    private final TemplateCsvParser parser = new TemplateCsvParser();

    @Test
    @DisplayName("Valid CSV with BOM, mixed date formats, and optional externalId parses cleanly")
    void parse_validCsvWithBomAndOptionalExternalId_succeeds() {
        String csv = "\uFEFFdate,symbol,assetType,type,quantity,price,externalId\n"
                + "2026-10-01,infy,STOCK,BUY,10,100.00,TRD-1\n"
                + "2026-10-02T14:30:00,INFY,STOCK,SELL,5,120.50,\n"
                + "2026-10-03 09:15:00,PPFAS_FLEXI,MUTUAL_FUND,BUY,12.5,80.1234,TRD-3\n";

        CsvParseResult result = parser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(3, result.totalRows());
        assertEquals(3, result.rows().size());
        assertTrue(result.errors().isEmpty());

        ParsedTransactionRow row1 = result.rows().get(0);
        assertEquals(2, row1.lineNumber());
        assertEquals("INFY", row1.symbol());
        assertEquals(AssetType.STOCK, row1.assetType());
        assertEquals(TransactionType.BUY, row1.transactionType());
        assertEquals(0, row1.quantity().compareTo(new BigDecimal("10")));
        assertEquals("TRD-1", row1.externalId());

        // Row 2 omitted externalId -> deterministic 64-char SHA-256 hex digest generated
        ParsedTransactionRow row2 = result.rows().get(1);
        assertEquals(3, row2.lineNumber());
        assertNotNull(row2.externalId());
        assertEquals(64, row2.externalId().length());

        // Re-parsing produces identical deterministic externalId
        CsvParseResult reparsed = parser.parse(csv.getBytes(StandardCharsets.UTF_8));
        assertEquals(row2.externalId(), reparsed.rows().get(1).externalId());
    }

    @Test
    @DisplayName("Invalid numbers, negative values, bad date, and bad types report accurate line numbers")
    void parse_invalidRowFields_collectsLineNumberedErrors() {
        String csv = "date,symbol,assetType,type,quantity,price\n"
                + "2026-10-01,TCS,STOCK,BUY,abc,100\n"          // line 2: bad qty
                + "2026-10-02,TCS,STOCK,BUY,-5,100\n"           // line 3: negative qty
                + "2026-10-03,TCS,STOCK,BUY,5,0\n"              // line 4: zero price
                + "not-a-date,TCS,STOCK,BUY,5,100\n"            // line 5: bad date
                + "2026-10-04,TCS,CRYPTO,BUY,5,100\n"           // line 6: invalid assetType
                + "2026-10-05,TCS,STOCK,DIVIDEND,5,100\n"       // line 7: invalid tx type
                + "2026-10-06,TCS,STOCK,BUY,1.1234567,100\n";   // line 8: qty scale > 6

        CsvParseResult result = parser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(7, result.totalRows());
        assertTrue(result.rows().isEmpty());
        assertEquals(7, result.errors().size());
        assertEquals(2, result.errors().get(0).getLineNumber());
        assertEquals(3, result.errors().get(1).getLineNumber());
        assertEquals(4, result.errors().get(2).getLineNumber());
        assertEquals(5, result.errors().get(3).getLineNumber());
        assertEquals(6, result.errors().get(4).getLineNumber());
        assertEquals(7, result.errors().get(5).getLineNumber());
        assertEquals(8, result.errors().get(6).getLineNumber());
    }

    @Test
    @DisplayName("Missing required header column fails fast")
    void parse_missingColumn_throwsIllegalArgument() {
        String csv = "date,symbol,type,quantity,price\n"
                + "2026-10-01,INFY,BUY,10,100\n";

        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(csv.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("Empty file and header-only file are rejected")
    void parse_emptyOrHeaderOnly_throwsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> parser.parse(new byte[0]));
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse("date,symbol,assetType,type,quantity,price\n".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("File exceeding 5,000 rows is rejected")
    void parse_moreThan5000Rows_throwsIllegalArgument() {
        StringBuilder sb = new StringBuilder("date,symbol,assetType,type,quantity,price\n");
        for (int i = 1; i <= TemplateCsvParser.MAX_ROWS + 1; i++) {
            sb.append("2026-10-01,INFY,STOCK,BUY,1,100,ID-").append(i).append("\n");
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> parser.parse(bytes));
        assertTrue(ex.getMessage().contains("5000"));
    }

    @Test
    @DisplayName("Broker alias headers (trade_id, trade_date, name, asset_type, transaction_type, price_per_unit) parse cleanly")
    void parse_brokerAliasHeadersWithNameAndExplicitTradeId_succeeds() {
        String csv = "trade_id,trade_date,symbol,name,asset_type,transaction_type,quantity,price_per_unit\n"
                + "TRD-101,01-Oct-2026,infy,Infosys Ltd,STOCK,BUY,10,1500.50\n"
                + "TRD-102,01-10-2026,INFY,Infosys Ltd,EQ,BUY,10,1500.50\n";

        CsvParseResult result = parser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(2, result.totalRows());
        assertTrue(result.errors().isEmpty());
        assertEquals(2, result.rows().size());

        ParsedTransactionRow row1 = result.rows().get(0);
        assertEquals("TRD-101", row1.externalId());
        assertTrue(row1.externalIdExplicit());
        assertEquals("Infosys Ltd", row1.assetName());
        assertEquals("INFY", row1.symbol());
        assertEquals(AssetType.STOCK, row1.assetType());

        ParsedTransactionRow row2 = result.rows().get(1);
        assertEquals("TRD-102", row2.externalId());
        assertTrue(row2.externalIdExplicit());
    }

    @Test
    @DisplayName("Mutual fund CSV without symbol derives deterministic <=20 char symbol from scheme name")
    void parse_mutualFundWithoutSymbol_derivesDeterministicSymbolFromName() {
        String csv = "date,scheme_name,asset_type,type,units,nav\n"
                + "2026-10-01,Parag Parikh Flexi Cap Fund Direct Growth,MUTUAL_FUND,BUY,10.5,82.40\n";

        CsvParseResult result = parser.parse(csv.getBytes(StandardCharsets.UTF_8));
        CsvParseResult reparsed = parser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(1, result.totalRows());
        assertTrue(result.errors().isEmpty());

        ParsedTransactionRow row = result.rows().get(0);
        assertEquals("Parag Parikh Flexi Cap Fund Direct Growth", row.assetName());
        assertNotNull(row.symbol());
        assertTrue(row.symbol().length() <= 20);
        assertEquals(row.symbol(), reparsed.rows().get(0).symbol());
    }

    @Test
    @DisplayName("Two near-identical mutual fund names (Direct vs Regular) derive distinct <=20 char symbols")
    void parse_nearIdenticalFundNames_produceDistinctSymbols() {
        String csv = "date,scheme_name,asset_type,type,units,nav\n"
                + "2026-10-01,HDFC Mid-Cap Opportunities Fund Direct Growth,MUTUAL_FUND,BUY,10,180.00\n"
                + "2026-10-01,HDFC Mid-Cap Opportunities Fund Regular Growth,MUTUAL_FUND,BUY,10,165.00\n";

        CsvParseResult result = parser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(2, result.rows().size());
        assertTrue(result.errors().isEmpty());

        String directSym = result.rows().get(0).symbol();
        String regularSym = result.rows().get(1).symbol();
        assertTrue(directSym.length() <= 20 && regularSym.length() <= 20);
        assertNotEquals(directSym, regularSym);
    }

    @Test
    @DisplayName("Identical rows without trade ID receive distinct #1 and #2 occurrence hashes and combine time column")
    void parse_noExternalIdIdenticalRowsAndTimeColumn_assignsOccurrenceHashes() {
        String csv = "date,time,symbol,assetType,type,quantity,price\n"
                + "2026-10-01,09:30:00,INFY,STOCK,BUY,10,1500\n"
                + "2026-10-01,09:30:00,INFY,STOCK,BUY,10,1500\n";

        CsvParseResult result = parser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(2, result.rows().size());
        assertTrue(result.errors().isEmpty());
        assertEquals(LocalDateTime.of(2026, 10, 1, 9, 30, 0), result.rows().get(0).transactionDate());
        assertNotEquals(result.rows().get(0).externalId(), result.rows().get(1).externalId());

        CsvParseResult reparsed = parser.parse(csv.getBytes(StandardCharsets.UTF_8));
        assertEquals(result.rows().get(0).externalId(), reparsed.rows().get(0).externalId());
        assertEquals(result.rows().get(1).externalId(), reparsed.rows().get(1).externalId());
    }

    @Test
    @DisplayName("Future-date check compares date against today in IST using injected Clock")
    void parse_futureDateCheck_usesIstClockDate() {
        // 2026-10-15T18:30:00Z is 2026-10-16T00:00:00+05:30 (Oct 16 in IST, Oct 15 in UTC)
        Clock fixedClock = Clock.fixed(Instant.parse("2026-10-15T18:30:00Z"), ZoneOffset.UTC);
        TemplateCsvParser istParser = new TemplateCsvParser(fixedClock);

        String csv = "date,symbol,assetType,type,quantity,price\n"
                + "2026-10-16T14:00:00,INFY,STOCK,BUY,5,1500\n"
                + "2026-10-17,INFY,STOCK,BUY,5,1500\n";

        CsvParseResult result = istParser.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(1, result.rows().size(), "Same-day trade in IST must be accepted even when UTC clock is Oct 15");
        assertEquals(1, result.errors().size(), "Tomorrow in IST (Oct 17) must be rejected as future");
        assertEquals(3, result.errors().get(0).getLineNumber());
    }

    @Test
    @DisplayName("Non-UTF-8 byte sequence is rejected")
    void parse_invalidUtf8Encoding_throwsIllegalArgument() {
        byte[] invalidUtf8 = new byte[]{(byte) 0xFF, (byte) 0xFE, 0x41, 0x42};
        assertThrows(IllegalArgumentException.class, () -> parser.parse(invalidUtf8));
    }
}
