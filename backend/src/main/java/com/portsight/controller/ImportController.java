package com.portsight.controller;

import com.portsight.dto.request.QuickHoldingsImportRequest;
import com.portsight.dto.request.StructuredImportRequest;
import com.portsight.dto.response.ImportBatchResponse;
import com.portsight.dto.response.ImportPreviewResponse;
import com.portsight.imports.ImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/portfolios/{portfolioId}/imports")
@Tag(name = "Imports", description = "CSV, mapped grid rows, and quick holdings import with preview and commit")
public class ImportController {

    private final ImportService importService;

    public ImportController(ImportService importService) {
        this.importService = importService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Preview (dryRun=true) or commit (dryRun=false) a CSV transaction import")
    public ResponseEntity<ImportPreviewResponse> importTransactions(
            @PathVariable Long portfolioId,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal UserDetails userDetails) {
        ImportPreviewResponse response = importService.importCsv(portfolioId, userDetails.getUsername(), file, dryRun);
        HttpStatus status = dryRun ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/rows")
    @Operation(summary = "Preview (dryRun=true) or commit (dryRun=false) normalized transaction rows (Excel/CSV mapper & copy-paste grid)")
    public ResponseEntity<ImportPreviewResponse> importStructuredRows(
            @PathVariable Long portfolioId,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @Valid @RequestBody StructuredImportRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        ImportPreviewResponse response = importService.importStructuredRows(
                portfolioId, userDetails.getUsername(), request, dryRun
        );
        HttpStatus status = dryRun ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/holdings")
    @Operation(summary = "Preview (dryRun=true) or commit (dryRun=false) initial holdings snapshot via Quick Setup")
    public ResponseEntity<ImportPreviewResponse> importQuickHoldings(
            @PathVariable Long portfolioId,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @Valid @RequestBody QuickHoldingsImportRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        ImportPreviewResponse response = importService.importQuickHoldings(
                portfolioId, userDetails.getUsername(), request, dryRun
        );
        HttpStatus status = dryRun ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    @GetMapping
    @Operation(summary = "List past import batches for a portfolio")
    public ResponseEntity<List<ImportBatchResponse>> getImportBatches(
            @PathVariable Long portfolioId,
            @AuthenticationPrincipal UserDetails userDetails) {
        List<ImportBatchResponse> batches = importService.getImportBatches(portfolioId, userDetails.getUsername());
        return ResponseEntity.ok(batches);
    }
}
