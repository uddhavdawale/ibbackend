package org.ib.ibbackend.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.ib.ibbackend.service.SensitiveFieldEncryptionService;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public class SensitiveFieldRequestFilter extends OncePerRequestFilter {
    private static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;
    private final SensitiveFieldEncryptionService encryptionService;

    public SensitiveFieldRequestFilter(SensitiveFieldEncryptionService encryptionService) {
        this.encryptionService = encryptionService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.equals("/api/login") || path.equals("/login") || path.equals("/api/auth/login")) {
            return true;
        }
        String contentType = request.getContentType();
        if (contentType == null
                || !contentType.toLowerCase(java.util.Locale.ROOT).startsWith(MediaType.APPLICATION_JSON_VALUE)) {
            return true;
        }
        return !encryptionService.isEncryptedRequestsOnly()
                && !"true".equalsIgnoreCase(request.getHeader("X-Encrypted-Fields"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                   HttpServletResponse response,
                                   FilterChain filterChain) throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_REQUEST_BYTES) {
            writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
                    "Request body exceeds the allowed size");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
        if (body.length > MAX_REQUEST_BYTES) {
            writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
                    "Request body exceeds the allowed size");
            return;
        }
        byte[] decryptedBody;
        try {
            decryptedBody = encryptionService.decryptSensitiveFields(body);
        } catch (SensitiveFieldEncryptionService.InvalidSensitiveFieldPayloadException ex) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                    "Sensitive request fields are missing valid encryption");
            return;
        } catch (IOException ex) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "Invalid JSON request body");
            return;
        }
        filterChain.doFilter(new DecryptedBodyRequest(request, decryptedBody), response);
    }

    private void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"success\":false,\"message\":\"" + message + "\"}");
    }

    private static final class DecryptedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private DecryptedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException("Non-blocking reads are not supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
