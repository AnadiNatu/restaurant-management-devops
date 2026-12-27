package com.example.demo.domain.port;

import com.example.demo.domain.model.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public interface PaymentGatewayPort {
    GatewayLink createLink(GatewayLinkRequest request);

    GatewayLink fetchLink(String linkId);

    void cancelLink(String linkId);

    /** Verifies the signature and parses the webhook. Throws if the signature is invalid. */
    Optional<GatewayEvent> parseWebhook(String rawPayload, String signature);

    record GatewayLinkRequest(String referenceId,
                              BigDecimal amount,
                              String currency,
                              String description,
                              String customerName,
                              String customerEmail,
                              Instant expiresAt,
                              Map<String, String> notes) {}

    record GatewayLink(String linkId, String shortUrl, PaymentStatus status, String paymentId) {}

    record GatewayEvent(String type, String linkId, String paymentId,
                        BigDecimal amountPaid, PaymentStatus status) {}
}