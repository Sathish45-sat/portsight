package com.portsight.integration;

import com.portsight.dto.request.AssetRequest;
import com.portsight.dto.request.PortfolioRequest;
import com.portsight.dto.request.PriceUpdateRequest;
import com.portsight.dto.request.RegisterRequest;
import com.portsight.dto.request.TransactionRequest;
import com.portsight.entity.AssetType;
import com.portsight.entity.TransactionType;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OwnershipIntegrationTest {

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

    private String tokenA;
    private String tokenB;
    private Long portfolioAId;
    private Long assetAId;

    @BeforeEach
    void setUp() throws Exception {
        snapshotRepository.deleteAll();
        transactionRepository.deleteAll();
        assetRepository.deleteAll();
        portfolioRepository.deleteAll();
        userRepository.deleteAll();

        tokenA = registerAndGetToken("usera@portsight.test", "Password123!");
        tokenB = registerAndGetToken("userb@portsight.test", "Password123!");

        // User A creates a portfolio, adds an asset, and records a transaction
        MvcResult portfolioResult = mockMvc.perform(post("/api/portfolios")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PortfolioRequest("User A Portfolio"))))
                .andExpect(status().isCreated())
                .andReturn();
        portfolioAId = objectMapper.readTree(portfolioResult.getResponse().getContentAsString()).get("id").asLong();

        AssetRequest assetRequest = AssetRequest.builder()
                .symbol("AAPL")
                .name("Apple Inc.")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("150.00"))
                .build();
        MvcResult assetResult = mockMvc.perform(post("/api/portfolios/{portfolioId}/assets", portfolioAId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assetRequest)))
                .andExpect(status().isCreated())
                .andReturn();
        assetAId = objectMapper.readTree(assetResult.getResponse().getContentAsString()).get("id").asLong();

        TransactionRequest txRequest = TransactionRequest.builder()
                .transactionType(TransactionType.BUY)
                .quantity(new BigDecimal("10"))
                .pricePerUnit(new BigDecimal("100.00"))
                .transactionDate(LocalDateTime.now().minusDays(1))
                .build();
        mockMvc.perform(post("/api/assets/{assetId}/transactions", assetAId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(txRequest)))
                .andExpect(status().isCreated());
    }

    private String registerAndGetToken(String email, String password) throws Exception {
        RegisterRequest req = new RegisterRequest(email, password);
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("token").asString();
    }

    @Test
    @DisplayName("User B cannot access or modify User A's portfolio")
    void userB_cannotAccessUserAPortfolio() throws Exception {
        mockMvc.perform(get("/api/portfolios")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/portfolios/{id}", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/portfolios/{id}", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PortfolioRequest("Hijacked"))))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/portfolios/{id}", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("User B cannot access, create, update price, or delete User A's assets")
    void userB_cannotAccessUserAAssets() throws Exception {
        mockMvc.perform(get("/api/portfolios/{portfolioId}/assets", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        AssetRequest assetReq = AssetRequest.builder()
                .symbol("MSFT")
                .name("Microsoft")
                .assetType(AssetType.STOCK)
                .currentPrice(new BigDecimal("300.00"))
                .build();
        mockMvc.perform(post("/api/portfolios/{portfolioId}/assets", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assetReq)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/assets/{id}", assetAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/assets/{id}/price", assetAId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PriceUpdateRequest(new BigDecimal("999.00")))))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/assets/{id}", assetAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("User B cannot read or record transactions on User A's asset")
    void userB_cannotAccessUserATransactions() throws Exception {
        mockMvc.perform(get("/api/assets/{assetId}/transactions", assetAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        TransactionRequest txReq = TransactionRequest.builder()
                .transactionType(TransactionType.SELL)
                .quantity(new BigDecimal("1"))
                .pricePerUnit(new BigDecimal("150.00"))
                .transactionDate(LocalDateTime.now().minusMinutes(5))
                .build();

        mockMvc.perform(post("/api/assets/{assetId}/transactions", assetAId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(txReq)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("User B cannot view User A's analytics dashboard")
    void userB_cannotAccessUserADashboard() throws Exception {
        mockMvc.perform(get("/api/portfolios/{portfolioId}/dashboard", portfolioAId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Missing token and garbage token both return 401 via JwtAuthenticationEntryPoint")
    void unauthenticatedOrInvalidToken_returns401() throws Exception {
        // Missing token
        mockMvc.perform(get("/api/portfolios"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        mockMvc.perform(get("/api/portfolios/{portfolioId}/dashboard", portfolioAId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Garbage token
        mockMvc.perform(get("/api/portfolios")
                        .header("Authorization", "Bearer this.is.a.garbage.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        mockMvc.perform(get("/api/portfolios/{portfolioId}/dashboard", portfolioAId)
                        .header("Authorization", "Bearer invalid-token-123"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }
}
