package com.portsight.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportBatchResponse {
    private Long id;
    private String fileName;
    private Integer rowsTotal;
    private Integer rowsImported;
    private Integer rowsSkipped;
    private Integer rowsErrored;
    private LocalDateTime createdAt;
}
