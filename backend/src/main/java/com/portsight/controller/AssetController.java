package com.portsight.controller;

import com.portsight.dto.request.AssetRequest;
import com.portsight.dto.request.LinkProviderSymbolRequest;
import com.portsight.dto.request.PriceUpdateRequest;
import com.portsight.dto.request.UpdatePriceModeRequest;
import com.portsight.dto.response.AssetResponse;
import com.portsight.price.PriceSyncService;
import com.portsight.service.AssetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Tag(name = "Assets", description = "Asset management and price sync controls within portfolios")
public class AssetController {

    private final AssetService assetService;
    private final PriceSyncService priceSyncService;

    public AssetController(AssetService assetService, PriceSyncService priceSyncService) {
        this.assetService = assetService;
        this.priceSyncService = priceSyncService;
    }

    @GetMapping("/api/portfolios/{portfolioId}/assets")
    @Operation(summary = "List all assets in a portfolio")
    public ResponseEntity<List<AssetResponse>> getAllForPortfolio(
            @PathVariable Long portfolioId,
            @AuthenticationPrincipal UserDetails userDetails) {
        List<AssetResponse> assets = assetService.getAllForPortfolio(portfolioId, userDetails.getUsername());
        return ResponseEntity.ok(assets);
    }

    @PostMapping("/api/portfolios/{portfolioId}/assets")
    @Operation(summary = "Add a new asset to a portfolio")
    public ResponseEntity<AssetResponse> create(
            @PathVariable Long portfolioId,
            @Valid @RequestBody AssetRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        AssetResponse created = assetService.create(portfolioId, request, userDetails.getUsername());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/api/assets/{id}")
    @Operation(summary = "Get an asset by ID")
    public ResponseEntity<AssetResponse> getById(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        AssetResponse asset = assetService.getById(id, userDetails.getUsername());
        return ResponseEntity.ok(asset);
    }

    @PutMapping("/api/assets/{id}/price")
    @Operation(summary = "Manually set asset price (switches asset to MANUAL mode)")
    public ResponseEntity<AssetResponse> updatePrice(
            @PathVariable Long id,
            @Valid @RequestBody PriceUpdateRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        AssetResponse updated = assetService.updatePrice(id, request, userDetails.getUsername());
        return ResponseEntity.ok(updated);
    }

    @PutMapping("/api/assets/{id}/provider-symbol")
    @Operation(summary = "Verify and link a provider symbol (AMFI scheme code or NSE/BSE ticker) and switch to AUTO mode")
    public ResponseEntity<AssetResponse> linkProviderSymbol(
            @PathVariable Long id,
            @Valid @RequestBody LinkProviderSymbolRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        AssetResponse updated = priceSyncService.linkProviderSymbol(
                id, userDetails.getUsername(), request.getProviderSymbol());
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/api/assets/{id}/price/refresh")
    @Operation(summary = "Manually trigger a live quote refresh for a linked asset (rate-limited)")
    public ResponseEntity<AssetResponse> refreshPrice(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        AssetResponse updated = priceSyncService.refreshAssetPrice(id, userDetails.getUsername());
        return ResponseEntity.ok(updated);
    }

    @PutMapping("/api/assets/{id}/price-mode")
    @Operation(summary = "Switch an asset's price mode between AUTO and MANUAL")
    public ResponseEntity<AssetResponse> updatePriceMode(
            @PathVariable Long id,
            @Valid @RequestBody UpdatePriceModeRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        AssetResponse updated = priceSyncService.updatePriceMode(
                id, userDetails.getUsername(), request.getPriceMode());
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/api/assets/{id}")
    @Operation(summary = "Delete an asset", description = "WARNING: Cascades and permanently deletes all associated transaction history.")
    public ResponseEntity<Void> delete(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        assetService.delete(id, userDetails.getUsername());
        return ResponseEntity.noContent().build(); // 204 No Content
    }
}
