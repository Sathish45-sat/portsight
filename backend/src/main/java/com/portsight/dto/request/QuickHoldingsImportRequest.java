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
public class QuickHoldingsImportRequest {
    private String sourceLabel;

    @Builder.Default
    private Boolean dayFirst = Boolean.TRUE;

    @NotEmpty(message = "At least one holding is required")
    private List<QuickHoldingRowRequest> holdings;
}
