package com.portsight.security;

import com.portsight.dto.response.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * Rejects oversized JSON import payloads (Content-Length or chunked stream > 5 MB)
 * with 413 Payload Too Large before Jackson parses the request body into memory.
 */
@Component
public class JsonRequestSizeLimitFilter extends OncePerRequestFilter {

    public static final long MAX_JSON_BODY_BYTES = 5L * 1024 * 1024;
    private static final int STATUS_PAYLOAD_TOO_LARGE = 413;

    private final ObjectMapper objectMapper;

    public JsonRequestSizeLimitFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        if (uri == null || !uri.contains("/imports/")) {
            return true;
        }
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase().startsWith("multipart/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > MAX_JSON_BODY_BYTES) {
            writePayloadTooLarge(request, response);
            return;
        }

        HttpServletRequest boundedRequest = new BoundedBodyRequestWrapper(request, MAX_JSON_BODY_BYTES);
        try {
            filterChain.doFilter(boundedRequest, response);
        } catch (PayloadTooLargeException ex) {
            if (!response.isCommitted()) {
                writePayloadTooLarge(request, response);
            }
        }
    }

    private void writePayloadTooLarge(HttpServletRequest request, HttpServletResponse response) throws IOException {
        ErrorResponse error = ErrorResponse.builder()
                .status(STATUS_PAYLOAD_TOO_LARGE)
                .error("Payload Too Large")
                .message("Import JSON payload exceeds the maximum allowed size of 5 MB")
                .path(request.getRequestURI())
                .build();
        response.setStatus(STATUS_PAYLOAD_TOO_LARGE);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), error);
    }

    private static class PayloadTooLargeException extends RuntimeException {
    }

    private static class BoundedBodyRequestWrapper extends HttpServletRequestWrapper {
        private final long maxBytes;

        BoundedBodyRequestWrapper(HttpServletRequest request, long maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream delegate = super.getInputStream();
            return new ServletInputStream() {
                private long bytesRead = 0;

                private void count(long n) {
                    if (n > 0) {
                        bytesRead += n;
                        if (bytesRead > maxBytes) {
                            throw new PayloadTooLargeException();
                        }
                    }
                }

                @Override
                public int read() throws IOException {
                    int b = delegate.read();
                    if (b != -1) {
                        count(1);
                    }
                    return b;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    int n = delegate.read(b, off, len);
                    count(n);
                    return n;
                }

                @Override
                public boolean isFinished() {
                    return delegate.isFinished();
                }

                @Override
                public boolean isReady() {
                    return delegate.isReady();
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    delegate.setReadListener(readListener);
                }
            };
        }
    }
}
