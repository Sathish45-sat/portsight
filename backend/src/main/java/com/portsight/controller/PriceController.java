package com.portsight.controller;

import com.portsight.entity.AssetType;
import com.portsight.price.PriceSyncService;
import com.portsight.price.SchemeSearchResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/prices")
@Tag(name = "Prices", description = "Search AMFI mutual fund schemes and NSE/BSE stock tickers")
public class PriceController {

    private final PriceSyncService priceSyncService;

    public PriceController(PriceSyncService priceSyncService) {
        this.priceSyncService = priceSyncService;
    }

    @GetMapping("/search")
    @Operation(summary = "Search mutual fund scheme codes (AMFI) or verify NSE/BSE stock tickers (Yahoo)")
    public ResponseEntity<List<SchemeSearchResult>> search(
            @RequestParam("q") String query,
            @RequestParam(defaultValue = "MUTUAL_FUND") AssetType assetType,
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(priceSyncService.searchQuotes(query, assetType, limit));
    }
}
