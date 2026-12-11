package org.ib.ibbackend.controller;

import org.ib.ibbackend.service.LoginCryptoService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/crypto/sensitive-fields")
public class SensitiveFieldCryptoController {
    private final LoginCryptoService loginCryptoService;

    public SensitiveFieldCryptoController(LoginCryptoService loginCryptoService) {
        this.loginCryptoService = loginCryptoService;
    }

    @GetMapping("/public-key")
    public ResponseEntity<Map<String, String>> getPublicKey() {
        try {
            Map<String, String> keyResponse = Map.of(
                    "algorithm", "RSA-OAEP-256+A256GCM",
                    "keyId", loginCryptoService.getSensitiveDataKeyId(),
                    "publicKeyPem", loginCryptoService.getSensitiveDataPublicKeyPem());
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(keyResponse);
        } catch (LoginCryptoService.InvalidLoginCryptoPayloadException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Sensitive field encryption is not configured");
        }
    }
}
