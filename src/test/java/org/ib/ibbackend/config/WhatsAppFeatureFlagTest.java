package org.ib.ibbackend.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.ib.ibbackend.controller.WhatsAppIntegrationController;
import org.ib.ibbackend.controller.WhatsAppWebhookController;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.repository.WhatsAppWebhookEventRepository;
import org.ib.ibbackend.service.AuditLogService;
import org.ib.ibbackend.service.WhatsAppCloudApiClient;
import org.ib.ibbackend.service.WhatsAppCredentialEncryptionService;
import org.ib.ibbackend.service.WhatsAppIntegrationService;
import org.ib.ibbackend.service.WhatsAppWebhookEventProcessor;
import org.ib.ibbackend.service.WhatsAppWebhookIngestionService;
import org.ib.ibbackend.service.WhatsAppWebhookSignatureVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WhatsAppFeatureFlagTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(WhatsAppComponentsConfiguration.class)
            .withBean(UserRepository.class, () -> mock(UserRepository.class))
            .withBean(WhatsAppIntegrationService.class, () -> mock(WhatsAppIntegrationService.class))
            .withBean(AuditLogService.class, () -> mock(AuditLogService.class))
            .withBean(WhatsAppWebhookIngestionService.class, () -> mock(WhatsAppWebhookIngestionService.class))
            .withBean(WhatsAppWebhookSignatureVerifier.class, () -> mock(WhatsAppWebhookSignatureVerifier.class))
            .withBean(WhatsAppWebhookEventRepository.class, () -> mock(WhatsAppWebhookEventRepository.class))
            .withBean(WhatsAppCredentialEncryptionService.class,
                    () -> mock(WhatsAppCredentialEncryptionService.class))
            .withBean(WhatsAppCloudApiClient.class, () -> mock(WhatsAppCloudApiClient.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void disablesEndpointsAndWorkerWhenFlagIsFalse() {
        contextRunner.withPropertyValues("app.whatsapp.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(WhatsAppIntegrationController.class);
            assertThat(context).doesNotHaveBean(WhatsAppWebhookController.class);
            assertThat(context).doesNotHaveBean(WhatsAppWebhookEventProcessor.class);
        });
    }

    @Test
    void enablesEndpointsAndWorkerWhenFlagIsTrue() {
        contextRunner.withPropertyValues("app.whatsapp.enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WhatsAppIntegrationController.class);
            assertThat(context).hasSingleBean(WhatsAppWebhookController.class);
            assertThat(context).hasSingleBean(WhatsAppWebhookEventProcessor.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @Import({
            WhatsAppIntegrationController.class,
            WhatsAppWebhookController.class,
            WhatsAppWebhookEventProcessor.class
    })
    static class WhatsAppComponentsConfiguration {
    }
}
