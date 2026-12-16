package com.portsight.imports.parser;

import java.util.List;

public interface BrokerCsvParser {

    boolean supports(List<String> normalizedHeaders);

    CsvParseResult parse(byte[] csvBytes);

    default CsvParseResult parseContent(String decodedContent) {
        return parse(decodedContent.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
