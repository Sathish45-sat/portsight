package com.portsight.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportPreviewResponse {
    private String fileName;
    private int totalRows;
    private int validRows;
    private int skippedCount;
    private int errorCount;
    private List<String> newAssets;
    private List<ImportPreviewRowResponse> previewRows;
    private List<ImportSkippedRowResponse> skippedRows;
    private List<ImportErrorResponse> errors;
    private boolean committed;
    private Long importBatchId;
    private Integer rowsImported;
    private Integer rowsSkipped;
    private Integer rowsErrored;
}
