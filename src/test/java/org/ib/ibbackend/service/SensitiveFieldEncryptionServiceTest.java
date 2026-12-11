package org.ib.ibbackend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.ib.ibbackend.filter.SensitiveFieldRequestFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SensitiveFieldEncryptionServiceTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void decryptsSensitiveFieldsBeforeControllerBindingAndLeavesOtherFieldsAlone() throws Exception {
        KeyPair pair = rsaKeyPair();
        SensitiveFieldEncryptionService encryptionService = encryptionService(pair, false);
        SensitiveFieldRequestFilter filter = new SensitiveFieldRequestFilter(encryptionService);
        Map<String, String> encryptedPhone = encrypt("9876543210", pair);
        byte[] body = objectMapper.writeValueAsBytes(Map.of(
                "phone", encryptedPhone,
                "items", new Object[]{Map.of("gstin", encrypt("27ABCDE1234F1Z5", pair))},
                "customerName", "Customer"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/customers");
        request.setContentType("application/json");
        request.addHeader("X-Encrypted-Fields", "true");
        request.setContent(body);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> controllerBody = new AtomicReference<>();
        FilterChain chain = (filteredRequest, filteredResponse) ->
                controllerBody.set(new String(filteredRequest.getInputStream().readAllBytes(), StandardCharsets.UTF_8));

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        var result = objectMapper.readTree(controllerBody.get());
        assertEquals("9876543210", result.get("phone").asText());
        assertEquals("27ABCDE1234F1Z5", result.get("items").get(0).get("gstin").asText());
        assertEquals("Customer", result.get("customerName").asText());
    }

    @Test
    void strictModeRejectsPlainSensitiveFieldsAndAcceptsEncryptedFormField() throws Exception {
        KeyPair pair = rsaKeyPair();
        SensitiveFieldEncryptionService encryptionService = encryptionService(pair, true);
        SensitiveFieldRequestFilter filter = new SensitiveFieldRequestFilter(encryptionService);
        byte[] body = objectMapper.writeValueAsBytes(Map.of("pan", "ABCDE1234F"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/signup");
        request.setContentType("application/json");
        request.setContent(body);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (filteredRequest, filteredResponse) ->
                fail("Plain sensitive data must not reach the controller in strict mode"));

        assertEquals(400, response.getStatus());
        assertEquals("9876543210", encryptionService.decryptSensitiveFormField(
                "phone", objectMapper.writeValueAsString(encrypt("9876543210", pair))));
    }

    @Test
    void strictModeAllowsEmptyOptionalSensitiveFieldsAlongsideEncryptedValues() throws Exception {
        KeyPair pair = rsaKeyPair();
        SensitiveFieldRequestFilter filter = new SensitiveFieldRequestFilter(encryptionService(pair, true));
        byte[] body = objectMapper.writeValueAsBytes(Map.of(
                "phone", encrypt("9876543210", pair),
                "dateOfBirth", "",
                "gstin", ""));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/signup");
        request.setContentType("application/json");
        request.addHeader("X-Encrypted-Fields", "true");
        request.setContent(body);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> controllerBody = new AtomicReference<>();

        filter.doFilter(request, response, (filteredRequest, filteredResponse) ->
                controllerBody.set(new String(filteredRequest.getInputStream().readAllBytes(), StandardCharsets.UTF_8)));

        assertEquals(200, response.getStatus());
        var result = objectMapper.readTree(controllerBody.get());
        assertEquals("9876543210", result.get("phone").asText());
        assertEquals("", result.get("dateOfBirth").asText());
        assertEquals("", result.get("gstin").asText());
    }

    @Test
    void sensitiveDataPublicKeyMatchesTheKeyUsedToDecryptRequests() throws Exception {
        KeyPair pair = rsaKeyPair();
        LoginCryptoService cryptoService = new LoginCryptoService(objectMapper,
                Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
        Map<String, String> encrypted = encrypt("1990-01-01", pair);
        String decrypted = cryptoService.decryptEncryptedPayload(
                encrypted.get("encryptedPayload"),
                encrypted.get("encryptedKey"),
                encrypted.get("iv"));
        String pem = cryptoService.getSensitiveDataPublicKeyPem();
        String encodedPublicKey = pem.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        assertArrayEquals(pair.getPublic().getEncoded(),
                KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(
                        Base64.getDecoder().decode(encodedPublicKey))).getEncoded());
        assertFalse(cryptoService.getSensitiveDataKeyId().isBlank());
        assertEquals("1990-01-01", decrypted);
    }

    private SensitiveFieldEncryptionService encryptionService(KeyPair pair, boolean strict) {
        LoginCryptoService cryptoService = new LoginCryptoService(objectMapper,
                Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
        return new SensitiveFieldEncryptionService(objectMapper, cryptoService, strict);
    }

    private KeyPair rsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private Map<String, String> encrypt(String plaintext, KeyPair pair) throws Exception {
        byte[] aesKey = new byte[32];
        byte[] iv = new byte[12];
        SecureRandom random = new SecureRandom();
        random.nextBytes(aesKey);
        random.nextBytes(iv);

        Cipher aesCipher = Cipher.getInstance("AES/GCM/NoPadding");
        aesCipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                new GCMParameterSpec(128, iv));
        byte[] encryptedPayload = aesCipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        Cipher rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
        rsaCipher.init(Cipher.ENCRYPT_MODE, pair.getPublic(), new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
        byte[] encryptedKey = rsaCipher.doFinal(aesKey);
        return Map.of(
                "encryptedPayload", Base64.getEncoder().encodeToString(encryptedPayload),
                "encryptedKey", Base64.getEncoder().encodeToString(encryptedKey),
                "iv", Base64.getEncoder().encodeToString(iv));
    }
}
