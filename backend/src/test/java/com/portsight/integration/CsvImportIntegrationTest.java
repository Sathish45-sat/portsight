package com.portsight.integration;

import com.portsight.dto.request.PortfolioRequest;
import com.portsight.dto.request.RegisterRequest;
import com.portsight.entity.Asset;
import com.portsight.repository.AssetRepository;
import com.portsight.repository.ImportBatchRepository;
import com.portsight.repository.PortfolioRepository;
import com.portsight.repository.PortfolioSnapshotRepository;
import com.portsight.repository.TransactionRepository;
import com.portsight.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CsvImportIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private PortfolioSnapshotRepository snapshotRepository;
    @Autowired
    private TransactionRepository transactionRepository;
    @Autowired
    private ImportBatchRepository importBatchRepository;
    @Autowired
    private AssetRepository assetRepository;
    @Autowired
    private PortfolioRepository portfolioRepository;
    @Autowired
    private UserRepository userRepository;

    private String tokenA;
    private String tokenB;
    private Long portfolioAId;

    @BeforeEach
    void setUp() throws Exception {
        snapshotRepository.deleteAll();
        transactionRepository.deleteAll();
        importBatchRepository.deleteAll();
        assetRepository.deleteAll();
        portfolioRepository.deleteAll();
        userRepository.deleteAll();

        tokenA = registerAndGetToken("importer@portsight.test", "Password123!");
        tokenB = registerAndGetToken("intruder@portsight.test", "Password123!");

        MvcResult res = mockMvc.perform(post("/api/portfolios")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PortfolioRequest("Import Portfolio"))))
                .andExpect(status().isCreated())
                .andReturn();
        portfolioAId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private String registerAndGetToken(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(email, password))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asString();
    }

    private MockMultipartFile csvFile(String filename, String content) {
        return new MockMultipartFile(
                "file",
                filename,
                "text/csv",
                content.getBytes(StandardCharsets.UTF_8)
        );
    }

    @Test
    @DisplayName("dryRun=true saves nothing; out-of-order CSV sorts chronologically and matches hand WAC + realized profit")
    void importCsv_previewThenCommitOutOfOrder_matchesHandCalculation() throws Exception {
        // Out-of-order: BUY 10@200 (Oct 3), SELL 5@120 (Oct 2), BUY 10@100 (Oct 1)
        // Chronological result:
        // 1. Oct 1: BUY 10 @ 100 -> qty=10, avg=100
        // 2. Oct 2: SELL 5 @ 120 -> realized=+100, qty=5, avg=100
        // 3. Oct 3: BUY 10 @ 200 -> qty=15, avg=(5*100 + 10*200)/15 = 166.6667
        String csv = "date,symbol,assetType,type,quantity,price,externalId\n"
                + "2026-10-03T10:00:00,INFY,STOCK,BUY,10,200.00,TX-3\n"
                + "2026-10-02T10:00:00,INFY,STOCK,SELL,5,120.00,TX-2\n"
                + "2026-10-01T10:00:00,INFY,STOCK,BUY,10,100.00,TX-1\n";

        MockMultipartFile file = csvFile("trades.csv", csv);

        // 1. Preview (dryRun=true)
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRows").value(3))
                .andExpect(jsonPath("$.validRows").value(3))
                .andExpect(jsonPath("$.errorCount").value(0))
                .andExpect(jsonPath("$.committed").value(false))
                .andExpect(jsonPath("$.newAssets[0]").value("INFY"));

        assertTrue(assetRepository.findByPortfolioId(portfolioAId).isEmpty(), "dryRun must not create assets");
        assertTrue(importBatchRepository.findByPortfolioIdOrderByCreatedAtDesc(portfolioAId).isEmpty());

        // 2. Commit (dryRun=false)
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.committed").value(true))
                .andExpect(jsonPath("$.rowsImported").value(3))
                .andExpect(jsonPath("$.importBatchId").isNumber());

        Asset infy = assetRepository.findByPortfolioId(portfolioAId).get(0);
        assertEquals(0, infy.getQuantityHeld().compareTo(new BigDecimal("15")));
        assertEquals(0, infy.getAvgBuyPrice().compareTo(new BigDecimal("166.6667")));

        // Verify dashboard realized profit is +100.00
        mockMvc.perform(get("/api/portfolios/{id}/dashboard", portfolioAId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRealizedProfit").value(100.0));

        // 3. Re-uploading the exact same file reports duplicate errors and leaves holdings unchanged
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCount").value(3));

        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isBadRequest());

        assertEquals(3, transactionRepository.findByAssetId(infy.getId()).size());
        assertEquals(1, importBatchRepository.findByPortfolioIdOrderByCreatedAtDesc(portfolioAId).size());
    }

    @Test
    @DisplayName("Oversell and failing rows report line numbers and roll back entire commit")
    void importCsv_oversellRow_reportsLineNumberAndSavesNothing() throws Exception {
        String csv = "date,symbol,assetType,type,quantity,price\n"
                + "2026-10-01,TCS,STOCK,BUY,5,3000\n"
                + "2026-10-02,TCS,STOCK,SELL,8,3200\n"; // line 3 oversell

        MockMultipartFile file = csvFile("oversell.csv", csv);

        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCount").value(1))
                .andExpect(jsonPath("$.errors[0].lineNumber").value(3));

        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isBadRequest());

        assertTrue(assetRepository.findByPortfolioId(portfolioAId).isEmpty(), "Failed commit must save nothing");
        assertTrue(transactionRepository.findByAssetPortfolioId(portfolioAId).isEmpty());
    }

    @Test
    @DisplayName("Backdated CSV rows on existing asset recompute WAC and holdings chronologically")
    void importCsv_backdatedRowsOnExistingAsset_recomputesWacAccurately() throws Exception {
        // First import an Oct 3 BUY 10 @ 200
        String newerCsv = "date,symbol,assetType,type,quantity,price,externalId\n"
                + "2026-10-03T10:00:00,RELIANCE,STOCK,BUY,10,200.00,NEW-1\n";
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(csvFile("newer.csv", newerCsv))
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isCreated());

        // Now import older Oct 1 BUY 10 @ 100 and Oct 2 SELL 5 @ 120
        String olderCsv = "date,symbol,assetType,type,quantity,price,externalId\n"
                + "2026-10-01T10:00:00,RELIANCE,STOCK,BUY,10,100.00,OLD-1\n"
                + "2026-10-02T10:00:00,RELIANCE,STOCK,SELL,5,120.00,OLD-2\n";
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(csvFile("older.csv", olderCsv))
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isCreated());

        Asset rel = assetRepository.findByPortfolioId(portfolioAId).get(0);
        assertEquals(0, rel.getQuantityHeld().compareTo(new BigDecimal("15")));
        assertEquals(0, rel.getAvgBuyPrice().compareTo(new BigDecimal("166.6667")));

        mockMvc.perform(get("/api/portfolios/{id}/dashboard", portfolioAId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRealizedProfit").value(100.0));
    }

    @Test
    @DisplayName("User B cannot preview, commit, or list import batches on User A's portfolio")
    void importCsv_otherUser_returns404() throws Exception {
        MockMultipartFile file = csvFile("trades.csv",
                "date,symbol,assetType,type,quantity,price\n2026-10-01,INFY,STOCK,BUY,10,100\n");

        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(file)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/portfolios/{id}/imports", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Non-CSV extension is rejected and batch history lists committed imports")
    void importCsv_nonCsvRejected_andBatchHistoryListed() throws Exception {
        MockMultipartFile txtFile = new MockMultipartFile(
                "file", "trades.txt", "text/plain",
                "date,symbol,assetType,type,quantity,price\n2026-10-01,INFY,STOCK,BUY,10,100\n".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(txtFile)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isBadRequest());

        MockMultipartFile validFile = csvFile("batch1.csv",
                "date,symbol,assetType,type,quantity,price\n2026-10-01,INFY,STOCK,BUY,10,100\n");
        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(validFile)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/portfolios/{id}/imports", portfolioAId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].fileName").value("batch1.csv"))
                .andExpect(jsonPath("$[0].rowsImported").value(1));
    }

    @Test
    @DisplayName("Same-day identical trades with distinct trade_ids and same-day BUY+SELL commit accurately")
    void importCsv_sameDayIdenticalTradesAndSameDaySell_succeeds() throws Exception {
        String csv = "trade_id,trade_date,symbol,name,asset_type,transaction_type,quantity,price_per_unit\n"
                + "TRD-1,2026-10-01,INFY,Infosys Limited,STOCK,BUY,10,1500.00\n"
                + "TRD-2,2026-10-01,INFY,Infosys Limited,STOCK,BUY,10,1500.00\n"
                + "TRD-3,2026-10-01,INFY,Infosys Limited,STOCK,SELL,5,1600.00\n";

        mockMvc.perform(multipart("/api/portfolios/{id}/imports", portfolioAId)
                        .file(csvFile("broker.csv", csv))
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rowsImported").value(3))
                .andExpect(jsonPath("$.previewRows.length()").value(3));

        Asset infy = assetRepository.findByPortfolioId(portfolioAId).get(0);
        assertEquals("Infosys Limited", infy.getName());
        assertEquals(0, infy.getQuantityHeld().compareTo(new BigDecimal("15")));
        assertEquals(0, infy.getAvgBuyPrice().compareTo(new BigDecimal("1500")));

        // Realized profit: SELL 5 @ 1600 with avg 1500 -> +500
        mockMvc.perform(get("/api/portfolios/{id}/dashboard", portfolioAId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRealizedProfit").value(500.0));
    }

    @Test
    @DisplayName("Structured rows endpoint validates, previews rows, and commits mapped/grid transactions")
    void importStructuredRows_previewAndCommit_succeeds() throws Exception {
        String payload = """
                {
                  "fileName": "zerodha-trades.xlsx",
                  "rows": [
                    {
                      "rowNumber": 1,
                      "date": "01-10-2026",
                      "symbol": "TCS",
                      "name": "Tata Consultancy Services",
                      "assetType": "STOCK",
                      "type": "BUY",
                      "quantity": "10",
                      "price": "3500.00",
                      "externalId": "ORD-1"
                    },
                    {
                      "rowNumber": 2,
                      "date": "2026-10-05",
                      "symbol": "TCS",
                      "assetType": "STOCK",
                      "type": "SELL",
                      "quantity": "4",
                      "price": "3800.00",
                      "externalId": "ORD-2"
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/portfolios/{id}/imports/rows", portfolioAId)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileName").value("zerodha-trades.xlsx"))
                .andExpect(jsonPath("$.validRows").value(2))
                .andExpect(jsonPath("$.errorCount").value(0))
                .andExpect(jsonPath("$.previewRows.length()").value(2))
                .andExpect(jsonPath("$.previewRows[0].assetName").value("Tata Consultancy Services"));

        mockMvc.perform(post("/api/portfolios/{id}/imports/rows", portfolioAId)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.committed").value(true))
                .andExpect(jsonPath("$.rowsImported").value(2));

        Asset tcs = assetRepository.findByPortfolioId(portfolioAId).get(0);
        assertEquals("Tata Consultancy Services", tcs.getName());
        assertEquals(0, tcs.getQuantityHeld().compareTo(new BigDecimal("6")));

        // User B blocked
        mockMvc.perform(post("/api/portfolios/{id}/imports/rows", portfolioAId)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Quick holdings setup creates initial positions with currentPrice and blocks duplicate/existing assets")
    void importQuickHoldings_createsInitialPositionsAndRejectsExisting() throws Exception {
        String payload = """
                {
                  "sourceLabel": "Quick Holdings Setup",
                  "holdings": [
                    {
                      "rowNumber": 1,
                      "symbol": "HDFCBANK",
                      "name": "HDFC Bank Ltd",
                      "assetType": "STOCK",
                      "quantity": "10",
                      "avgBuyPrice": "1500",
                      "currentPrice": "1700"
                    },
                    {
                      "rowNumber": 2,
                      "symbol": "PPFAS_FLEXI",
                      "name": "Parag Parikh Flexi Cap",
                      "assetType": "MUTUAL_FUND",
                      "quantity": "50",
                      "avgBuyPrice": "70",
                      "currentPrice": "80"
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/portfolios/{id}/imports/holdings", portfolioAId)
                        .param("dryRun", "false")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rowsImported").value(2));

        // Dashboard should show invested = 15000 + 3500 = 18500, current = 17000 + 4000 = 21000, unrealized = +2500
        mockMvc.perform(get("/api/portfolios/{id}/dashboard", portfolioAId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalInvestment").value(18500.0))
                .andExpect(jsonPath("$.totalPortfolioValue").value(21000.0))
                .andExpect(jsonPath("$.totalUnrealizedProfit").value(2500.0));

        // Second quick holdings import for an already-funded symbol fails validation in preview
        mockMvc.perform(post("/api/portfolios/{id}/imports/holdings", portfolioAId)
                        .param("dryRun", "true")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCount").value(2));
    }
}
