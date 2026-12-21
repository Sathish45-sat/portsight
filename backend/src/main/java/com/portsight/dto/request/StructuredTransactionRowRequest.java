package com.portsight.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StructuredTransactionRowRequest {
    private Integer rowNumber;
    private String date;
    private String time;
    private String symbol;
    private String name;
    private String assetType;
    private String type;
    private String quantity;
    private String price;
    private String externalId;
}
