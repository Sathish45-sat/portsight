package com.portsight.price;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

@Component
public class JavaPriceHttpClient implements PriceHttpClient {

    private final HttpClient httpClient;
    private final Duration readTimeout;
    private final String defaultUserAgent;

    public JavaPriceHttpClient(
            @Value("${app.price-sync.http.connect-timeout-ms:4000}") long connectTimeoutMs,
            @Value("${app.price-sync.http.read-timeout-ms:6000}") long readTimeoutMs,
            @Value("${app.price-sync.http.user-agent:PortSight-Portfolio-Tracker/1.1}") String defaultUserAgent) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.readTimeout = Duration.ofMillis(readTimeoutMs);
        this.defaultUserAgent = defaultUserAgent;
    }

    @Override
    public HttpResponseData get(String url, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(readTimeout)
                .header("User-Agent", defaultUserAgent)
                .GET();
        if (headers != null) {
            headers.forEach(builder::header);
        }
        HttpResponse<String> response = httpClient.send(
                builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );
        return new HttpResponseData(response.statusCode(), response.body());
    }
}
