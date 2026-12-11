package org.ib.ibbackend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

@Service
public class SensitiveFieldEncryptionService {
    private static final Set<String> ENVELOPE_PROPERTIES =
            Set.of("encryptedPayload", "encryptedKey", "iv");
    private final ObjectMapper objectMapper;
    private final LoginCryptoService loginCryptoService;
    private final boolean encryptedRequestsOnly;

    public SensitiveFieldEncryptionService(
            ObjectMapper objectMapper,
            LoginCryptoService loginCryptoService,
            @Value("${app.security.sensitive-data.encrypted-requests-only:false}")
            boolean encryptedRequestsOnly) {
        this.objectMapper = objectMapper;
        this.loginCryptoService = loginCryptoService;
        this.encryptedRequestsOnly = encryptedRequestsOnly;
    }

    public byte[] decryptSensitiveFields(byte[] requestBody) throws IOException {
        JsonNode root = objectMapper.readTree(requestBody);
        if (root == null) {
            return requestBody;
        }
        boolean changed = transform(root);
        return changed ? objectMapper.writeValueAsBytes(root) : requestBody;
    }

    public String decryptSensitiveFormField(String fieldName, String value) {
        if (!isSensitiveField(fieldName) || value == null || value.isBlank()) {
            return value;
        }
        try {
            JsonNode envelope = objectMapper.readTree(value);
            if (isEncryptedEnvelope(envelope)) {
                return decrypt(envelope);
            }
        } catch (IOException ignored) {
            // Plain form values are accepted only in compatibility mode.
        }
        if (encryptedRequestsOnly) {
            throw new InvalidSensitiveFieldPayloadException();
        }
        return value;
    }

    public boolean isEncryptedRequestsOnly() {
        return encryptedRequestsOnly;
    }

    private boolean transform(JsonNode node) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            boolean changed = false;
            Iterator<String> names = object.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                JsonNode value = object.get(name);
                if (isSensitiveField(name) && value != null && !value.isNull()) {
                    if (value.isTextual() && value.textValue().isEmpty()) {
                        continue;
                    }
                    if (isEncryptedEnvelope(value)) {
                        object.put(name, decrypt(value));
                        changed = true;
                    } else if (encryptedRequestsOnly) {
                        throw new InvalidSensitiveFieldPayloadException();
                    }
                } else {
                    changed |= transform(value);
                }
            }
            return changed;
        }
        if (node.isArray()) {
            boolean changed = false;
            for (JsonNode child : node) {
                changed |= transform(child);
            }
            return changed;
        }
        return false;
    }

    private boolean isEncryptedEnvelope(JsonNode value) {
        if (value == null || !value.isObject() || value.size() != ENVELOPE_PROPERTIES.size()) {
            return false;
        }
        for (String property : ENVELOPE_PROPERTIES) {
            if (!value.hasNonNull(property) || !value.get(property).isTextual()) {
                return false;
            }
        }
        return true;
    }

    private String decrypt(JsonNode envelope) {
        try {
            return loginCryptoService.decryptEncryptedPayload(
                    envelope.get("encryptedPayload").textValue(),
                    envelope.get("encryptedKey").textValue(),
                    envelope.get("iv").textValue());
        } catch (RuntimeException ex) {
            throw new InvalidSensitiveFieldPayloadException();
        }
    }

    private boolean isSensitiveField(String name) {
        String normalized = name.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        return normalized.endsWith("phone")
                || normalized.endsWith("phonenumber")
                || normalized.endsWith("phoneno")
                || normalized.endsWith("mobile")
                || normalized.endsWith("mobilenumber")
                || normalized.endsWith("mobileno")
                || normalized.endsWith("telephone")
                || normalized.endsWith("gstin")
                || normalized.endsWith("gstnumber")
                || normalized.endsWith("gstno")
                || normalized.endsWith("pan")
                || normalized.endsWith("pannumber")
                || normalized.endsWith("dateofbirth")
                || normalized.equals("dob")
                || normalized.endsWith("birthdate");
    }

    public static final class InvalidSensitiveFieldPayloadException extends RuntimeException {
        public InvalidSensitiveFieldPayloadException() {
            super("Sensitive fields must use a valid encrypted payload");
        }
    }
}
