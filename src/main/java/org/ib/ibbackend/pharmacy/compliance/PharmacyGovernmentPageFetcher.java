package org.ib.ibbackend.pharmacy.compliance;

import org.springframework.web.util.HtmlUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.HttpURLConnection;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class PharmacyGovernmentPageFetcher {
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final Pattern NON_CONTENT = Pattern.compile(
            "(?is)<(script|style|noscript)[^>]*>.*?</\\1>|<!--.*?-->");
    private static final Pattern HTML_TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern WHITESPACE = Pattern.compile("(?U)\\s+");

    public FetchResult fetch(PharmacyGovernmentSourceCatalog.Source source, String etag,
                             String lastModified) throws IOException {
        URI uri = URI.create(source.url());
        String host = uri.getHost();
        boolean allowlisted = PharmacyGovernmentSourceCatalog.SOURCES.stream()
                .anyMatch(known -> URI.create(known.url()).getHost().equalsIgnoreCase(host));
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !allowlisted) {
            throw new IllegalArgumentException("Only configured HTTPS government sources can be checked");
        }
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(3_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "text/html,application/xhtml+xml");
        connection.setRequestProperty("User-Agent", "Retail365-Compliance-Review/1.0");
        setConditionalHeader(connection, "If-None-Match", etag);
        setConditionalHeader(connection, "If-Modified-Since", lastModified);
        try {
            int status = connection.getResponseCode();
            String responseEtag = safeHeader(connection, "ETag", 512);
            String responseModified = safeHeader(connection, "Last-Modified", 256);
            if (status == 304) {
                return new FetchResult(status, null, responseEtag, responseModified, null);
            }
            if (status != 200) {
                return new FetchResult(status, null, responseEtag, responseModified,
                        "Government source returned HTTP " + status);
            }

            String contentType = connection.getHeaderField("Content-Type") == null
                    ? "" : connection.getHeaderField("Content-Type")
                    .toLowerCase(Locale.ROOT);
            if (!contentType.contains("text/html") && !contentType.contains("application/xhtml+xml")) {
                return new FetchResult(status, null, responseEtag, responseModified,
                        "Government source did not return an HTML page");
            }
            byte[] bytes;
            try (InputStream body = connection.getInputStream()) {
                bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
            }
            if (bytes.length > MAX_RESPONSE_BYTES) {
                return new FetchResult(status, null, responseEtag, responseModified,
                        "Government source page exceeded the 2 MB safety limit");
            }
            String html = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            String text = normalizePageText(html);
            if (text.isBlank()) {
                return new FetchResult(status, null, responseEtag, responseModified,
                        "Government source page contained no readable text");
            }
            return new FetchResult(status, text, responseEtag, responseModified, null);
        } finally {
            connection.disconnect();
        }
    }

    static String normalizePageText(String html) {
        String withoutNonContent = NON_CONTENT.matcher(html).replaceAll(" ");
        String withoutTags = HTML_TAG.matcher(withoutNonContent).replaceAll(" ");
        return WHITESPACE.matcher(HtmlUtils.htmlUnescape(withoutTags)).replaceAll(" ").trim();
    }

    private void setConditionalHeader(HttpURLConnection connection, String name, String value) {
        if (value != null && !value.isBlank() && value.length() <= 512
                && value.chars().allMatch(character -> character >= 32 && character <= 126)) {
            connection.setRequestProperty(name, value);
        }
    }

    private String safeHeader(HttpURLConnection connection, String name, int maximumLength) {
        String value = connection.getHeaderField(name);
        if (value == null || value.length() > maximumLength
                || !value.chars().allMatch(character -> character >= 32 && character <= 126)) {
            return null;
        }
        return value;
    }

    public record FetchResult(int status, String pageText, String etag,
                              String lastModified, String error) {
    }
}
