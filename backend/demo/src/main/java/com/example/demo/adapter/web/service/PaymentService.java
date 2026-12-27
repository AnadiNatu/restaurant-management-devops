package com.example.demo.adapter.web.service;

import com.example.demo.adapter.web.dto.PaymentDto;

public interface PaymentService {
    PaymentDto.QrResponse createQr(Long orderId, String actorEmail);
    PaymentDto.StatusResponse getStatus(Long orderId);
    void handleWebhook(String rawPayload, String signature);
}