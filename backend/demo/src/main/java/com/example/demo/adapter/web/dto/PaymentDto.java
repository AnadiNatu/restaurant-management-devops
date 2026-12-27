package com.example.demo.adapter.web.dto;

import com.example.demo.domain.model.enums.OrderStatus;
import com.example.demo.domain.model.enums.PaymentStatus;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

public class PaymentDto {
    @Data
    public static class QrResponse {
        private Long paymentId;
        private Long orderId;
        private BigDecimal amount;
        private String currency;
        /** data:image/png;base64,... — null once the payment is no longer payable */
        private String qrImage;
        private String paymentUrl;
        private Instant expiresAt;
        private PaymentStatus status;
    }

    @Data
    public static class StatusResponse {
        private Long orderId;
        private OrderStatus orderStatus;
        private PaymentStatus paymentStatus;
        private BigDecimal amount;
        private String currency;
        private String paymentUrl;
        private Instant expiresAt;
        private Instant paidAt;
        private String razorpayPaymentId;
        private boolean paid;
    }
}