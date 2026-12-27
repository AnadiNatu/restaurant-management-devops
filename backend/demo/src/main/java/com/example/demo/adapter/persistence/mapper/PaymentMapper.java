package com.example.demo.adapter.persistence.mapper;

import com.example.demo.adapter.persistence.entity.PaymentEntity;
import com.example.demo.domain.model.Payment;
import com.example.demo.domain.model.enums.PaymentStatus;
import org.springframework.stereotype.Component;

@Component
public class PaymentMapper {

    public Payment toDomain(PaymentEntity e) {
        if (e == null) return null;
        return Payment.builder()
                .id(e.getId())
                .orderId(e.getOrderId())
                .provider(e.getProvider())
                .providerLinkId(e.getProviderLinkId())
                .providerPaymentId(e.getProviderPaymentId())
                .referenceId(e.getReferenceId())
                .amount(e.getAmount())
                .currency(e.getCurrency())
                .status(PaymentStatus.valueOf(e.getStatus()))
                .shortUrl(e.getShortUrl())
                .expiresAt(e.getExpiresAt())
                .paidAt(e.getPaidAt())
                .createdBy(e.getCreatedBy())
                .createdAt(e.getCreatedAt())
                .updatedAt(e.getUpdatedAt())
                .build();
    }

    public PaymentEntity toEntity(Payment p) {
        if (p == null) return null;
        return PaymentEntity.builder()
                .id(p.getId())
                .orderId(p.getOrderId())
                .provider(p.getProvider())
                .providerLinkId(p.getProviderLinkId())
                .providerPaymentId(p.getProviderPaymentId())
                .referenceId(p.getReferenceId())
                .amount(p.getAmount())
                .currency(p.getCurrency())
                .status(p.getStatus().name())
                .shortUrl(p.getShortUrl())
                .expiresAt(p.getExpiresAt())
                .paidAt(p.getPaidAt())
                .createdBy(p.getCreatedBy())
                .createdAt(p.getCreatedAt())
                .updatedAt(p.getUpdatedAt())
                .build();
    }
}