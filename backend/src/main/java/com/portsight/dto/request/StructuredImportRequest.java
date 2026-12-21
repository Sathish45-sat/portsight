package com.portsight.dto.request;

import jakarta.validation.constraints.NotEmpty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StructuredImportRequest {
    private String fileName;

    @Builder.Default
    private Boolean dayFirst = Boolean.TRUE;

    @NotEmpty(message = "At least one transaction row is required")
    private List<StructuredTransactionRowRequest> rows;
}
