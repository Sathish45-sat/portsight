package com.portsight.exception;

import com.portsight.dto.response.ImportErrorResponse;

import java.util.List;

public class CsvImportValidationException extends RuntimeException {

    private final List<ImportErrorResponse> errors;

    public CsvImportValidationException(String message, List<ImportErrorResponse> errors) {
        super(message);
        this.errors = errors;
    }

    public List<ImportErrorResponse> getErrors() {
        return errors;
    }
}
