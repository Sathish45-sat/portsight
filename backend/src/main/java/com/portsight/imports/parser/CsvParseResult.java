package com.portsight.imports.parser;

import com.portsight.dto.response.ImportErrorResponse;

import java.util.List;

public record CsvParseResult(
        int totalRows,
        List<ParsedTransactionRow> rows,
        List<ImportErrorResponse> errors
) {
}
