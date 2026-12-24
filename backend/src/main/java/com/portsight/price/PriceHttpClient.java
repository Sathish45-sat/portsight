package com.portsight.price;

import java.io.IOException;
import java.util.Map;

public interface PriceHttpClient {

    HttpResponseData get(String url, Map<String, String> headers) throws IOException, InterruptedException;

    record HttpResponseData(int statusCode, String body) {
    }
}
