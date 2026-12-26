package com.portsight.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class LinkProviderSymbolRequest {

    @NotBlank(message = "Provider symbol is required")
    @Size(max = 32, message = "Provider symbol must not exceed 32 characters")
    private String providerSymbol;
}
