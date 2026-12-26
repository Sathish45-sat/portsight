package com.portsight.integration;

import com.portsight.dto.request.AssetRequest;
import com.portsight.dto.request.LinkProviderSymbolRequest;
import com.portsight.dto.request.PortfolioRequest;
import com.portsight.dto.request.PriceUpdateRequest;
import com.portsight.dto.request.RegisterRequest;
import com.portsight.dto.request.UpdatePriceModeRequest;
import com.portsight.entity.Asset;
import com.portsight.entity.AssetType;
import com.portsight.entity.PriceMode;
import com.portsight.entity.PriceSource;
import com.portsight.price.AmfiMutualFundPriceProvider;
import com.portsight.price.PriceHttpClient;
import com.portsight.price.RefreshRateLimiter;
import com.portsight.repository.AssetRepository;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PriceControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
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
    @Autowired
    private AmfiMutualFundPriceProvider amfiProvider;
    @Autowired
    private RefreshRateLimiter refreshRateLimiter;

    @MockitoBean
    private PriceHttpClient priceHttpClient;

    private String tokenA;
    private String tokenB;
    private Long stockAssetId;
    private Long mfAssetId;

    @BeforeEach
    void setUp() throws Exception {
        snapshotRepository.deleteAll();
        transactionRepository.deleteAll();
        assetRepository.deleteAll();
        portfolioRepository.deleteAll();
        userRepository.deleteAll();
        amfiProvider.invalidateCache();
        refreshRateLimiter.reset();

        tokenA = registerAndGetToken("syncuser@portsight.test", "Password123!");
        tokenB = registerAndGetToken("otheruser@portsight.test", "Password123!");

        MvcResult portRes = mockMvc.perform(post("/api/portfolios")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PortfolioRequest("Sync Portfolio"))))
                .andExpect(status().isCreated())
                .andReturn();
        Long portfolioId = objectMapper.readTree(portRes.getResponse().getContentAsString()).get("id").asLong();

        MvcResult stockRes = mockMvc.perform(post("/api/portfolios/{id}/assets", portfolioId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AssetRequest("INFY", "Infosys Ltd", AssetType.STOCK, new BigDecimal("1500.00")))))
                .andExpect(status().isCreated())
                .andReturn();
        stockAssetId = objectMapper.readTree(stockRes.getResponse().getContentAsString()).get("id").asLong();

        MvcResult mfRes = mockMvc.perform(post("/api/portfolios/{id}/assets", portfolioId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new AssetRequest("PARAGPARIKHFL_123456", "Parag Parikh Flexi Cap", AssetType.MUTUAL_FUND, new BigDecimal("75.00")))))
                .andExpect(status().isCreated())
                .andReturn();
        mfAssetId = objectMapper.readTree(mfRes.getResponse().getContentAsString()).get("id").asLong();
    }

    private String registerAndGetToken(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(email, password))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asString();
    }

    private String buildAmfiSample() {
        String todayNavDate = LocalDate.now().format(DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH));
        return "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date\n"
                + "122639;INF879O01027;-;Parag Parikh Flexi Cap Fund - Direct Plan - Growth;85.5000;" + todayNavDate + "\n"
                + "122640;INF879O01019;-;Parag Parikh Flexi Cap Fund - Regular Plan - Growth;77.2500;" + todayNavDate + "\n";
    }

    private String buildYahooQuote(String symbol, String name, String price) {
        long nowSec = System.currentTimeMillis() / 1000L;
        return """
                {
                  "chart": {
                    "result": [
                      {
                        "meta": {
                          "currency": "INR",
                          "symbol": "%s",
                          "regularMarketPrice": %s,
                          "regularMarketTime": %d,
                          "longName": "%s"
                        }
                      }
                    ],
                    "error": null
                  }
                }
                """.formatted(symbol, price, nowSec, name);
    }

    @Test
    @DisplayName("Search, link, refresh, manual price override, and ownership isolation work cleanly")
    void priceEndpoints_fullLifecycleAndOwnership() throws Exception {
        String amfiText = buildAmfiSample();
        when(priceHttpClient.get(anyString(), any())).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            if (url.contains("amfiindia")) {
                return new PriceHttpClient.HttpResponseData(200, amfiText);
            }
            if (url.contains("INFY.NS")) {
                return new PriceHttpClient.HttpResponseData(200, buildYahooQuote("INFY.NS", "Infosys Limited", "1875.25"));
            }
            return new PriceHttpClient.HttpResponseData(200, "{\"chart\":{\"result\":[],\"error\":null}}");
        });

        // 1. Search AMFI mutual funds
        mockMvc.perform(get("/api/prices/search")
                        .param("q", "Parag Parikh")
                        .param("assetType", "MUTUAL_FUND")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].providerSymbol").value("122639"))
                .andExpect(jsonPath("$[0].plan").value("Direct"));

        // 2. Switching unlinked asset to AUTO fails cleanly
        mockMvc.perform(put("/api/assets/{id}/price-mode", mfAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdatePriceModeRequest(PriceMode.AUTO))))
                .andExpect(status().isBadRequest());

        // 3. Link invalid symbol returns 400 and keeps MANUAL
        mockMvc.perform(put("/api/assets/{id}/provider-symbol", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LinkProviderSymbolRequest("BADTICKER.NS"))))
                .andExpect(status().isBadRequest());

        // 4. Link INFY.NS and 122639 -> transitions to AUTO with fetched price
        mockMvc.perform(put("/api/assets/{id}/provider-symbol", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LinkProviderSymbolRequest("INFY.NS"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.providerSymbol").value("INFY.NS"))
                .andExpect(jsonPath("$.priceMode").value("AUTO"))
                .andExpect(jsonPath("$.priceSource").value("STOCK_API"))
                .andExpect(jsonPath("$.currentPrice").value(1875.25))
                .andExpect(jsonPath("$.stale").value(false));

        mockMvc.perform(put("/api/assets/{id}/provider-symbol", mfAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LinkProviderSymbolRequest("122639"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.providerSymbol").value("122639"))
                .andExpect(jsonPath("$.priceMode").value("AUTO"))
                .andExpect(jsonPath("$.priceSource").value("MUTUAL_FUND_API"))
                .andExpect(jsonPath("$.currentPrice").value(85.5));

        // 5. Manual price edit flips mode back to MANUAL
        mockMvc.perform(put("/api/assets/{id}/price", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PriceUpdateRequest(new BigDecimal("1900.00")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceMode").value("MANUAL"))
                .andExpect(jsonPath("$.priceSource").value("MANUAL"))
                .andExpect(jsonPath("$.stale").value(false));

        // 6. Toggle back to AUTO succeeds since providerSymbol is linked
        mockMvc.perform(put("/api/assets/{id}/price-mode", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdatePriceModeRequest(PriceMode.AUTO))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceMode").value("AUTO"));

        // 7. User B blocked with 404 on link, refresh, and mode endpoints
        mockMvc.perform(put("/api/assets/{id}/provider-symbol", stockAssetId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LinkProviderSymbolRequest("INFY.NS"))))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/assets/{id}/price/refresh", stockAssetId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/assets/{id}/price-mode", stockAssetId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdatePriceModeRequest(PriceMode.MANUAL))))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Manual refresh preserves old price on 503 source outage and enforces 429 per-user rate limit")
    void refreshPrice_outageReturns503AndRateLimitReturns429() throws Exception {
        when(priceHttpClient.get(anyString(), any())).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            if (url.contains("INFY.NS")) {
                return new PriceHttpClient.HttpResponseData(200, buildYahooQuote("INFY.NS", "Infosys Limited", "1820.00"));
            }
            return new PriceHttpClient.HttpResponseData(503, "");
        });

        // Link first while Yahoo works
        mockMvc.perform(put("/api/assets/{id}/provider-symbol", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LinkProviderSymbolRequest("INFY.NS"))))
                .andExpect(status().isOk());

        // Simulate upstream failure -> refresh returns 503 and preserves 1820.00
        when(priceHttpClient.get(anyString(), any())).thenReturn(new PriceHttpClient.HttpResponseData(503, ""));
        mockMvc.perform(post("/api/assets/{id}/price/refresh", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isServiceUnavailable());

        Asset intact = assetRepository.findById(stockAssetId).orElseThrow();
        assertEquals(0, intact.getCurrentPrice().compareTo(new BigDecimal("1820.00")));
        assertEquals(PriceSource.STOCK_API, intact.getPriceSource());

        // Restore upstream and exceed 10/min rate limit -> 11th call returns 429
        when(priceHttpClient.get(anyString(), any())).thenReturn(
                new PriceHttpClient.HttpResponseData(200, buildYahooQuote("INFY.NS", "Infosys Limited", "1825.00")));
        for (int i = 0; i < 9; i++) {
            mockMvc.perform(post("/api/assets/{id}/price/refresh", stockAssetId)
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/assets/{id}/price/refresh", stockAssetId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().is(429));
    }
}
