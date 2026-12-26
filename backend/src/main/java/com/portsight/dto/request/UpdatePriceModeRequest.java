package com.portsight.dto.request;

import com.portsight.entity.PriceMode;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UpdatePriceModeRequest {

    @NotNull(message = "Price mode is required (AUTO or MANUAL)")
    private PriceMode priceMode;
}
