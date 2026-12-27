package com.example.demo.adapter.web.service.impl;

import com.example.demo.adapter.web.dto.PaymentDto;
import com.example.demo.adapter.web.service.PaymentService;
import com.example.demo.config.QrCodeGenerator;
import com.example.demo.config.RazorPayProperties;
import com.example.demo.domain.model.Order;
import com.example.demo.domain.model.Payment;
import com.example.demo.domain.model.enums.OrderStatus;
import com.example.demo.domain.model.enums.PaymentStatus;
import com.example.demo.domain.port.OrderPort;
import com.example.demo.domain.port.PaymentGatewayPort;
import com.example.demo.domain.port.PaymentPort;
import com.example.demo.exception.InvalidOperationException;
import com.example.demo.exception.PaymentGatewayException;
import com.example.demo.exception.ResourceNotFoundException;
import com.example.demo.notification_email.EmailService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentServiceImpl.class);
    private static final String PROVIDER = "RAZORPAY";
    private static final BigDecimal MIN_AMOUNT = new BigDecimal("1.00");
    // Razorpay requires expire_by to be at least 15 minutes ahead
    private static final int MIN_EXPIRY_MINUTES = 16;

    private final PaymentPort paymentPort;
    private final PaymentGatewayPort gateway;
    private final OrderPort orderPort;
    private final EmailService emailService;
    private final QrCodeGenerator qrCodeGenerator;
    private final RazorPayProperties props;

    // ── Create QR ────────────────────────────────────────────────────────────

    @Override
    @Transactional
    public PaymentDto.QrResponse createQr(Long orderId, String actorEmail) {
        Order order = orderPort.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

        if (order.getStatus() == OrderStatus.PAID) {
            throw new InvalidOperationException("createPaymentQr", "Order is already paid");
        }
        if (order.getStatus() != OrderStatus.BILLED) {
            throw new InvalidOperationException("createPaymentQr", "Generate the bill before requesting payment");
        }

        BigDecimal amount = order.getTotalAmount() == null
                ? BigDecimal.ZERO
                : order.getTotalAmount().setScale(2, RoundingMode.HALF_UP);

        if (amount.compareTo(MIN_AMOUNT) < 0) {
            throw new InvalidOperationException("createPaymentQr", "Payable amount must be at least ₹1.00");
        }

        // Reuse a still-valid QR instead of creating duplicates
        Optional<Payment> latest = paymentPort.findLatestByOrderId(orderId);
        if (latest.isPresent() && latest.get().getStatus() == PaymentStatus.CREATED) {
            Payment existing = syncWithGateway(latest.get());

            if (existing.getStatus() == PaymentStatus.PAID) {
                return toQrResponse(existing);
            }

            if (existing.getStatus() == PaymentStatus.CREATED) {
                boolean sameAmount = existing.getAmount().compareTo(amount) == 0;
                boolean stillValid = existing.getExpiresAt() != null
                        && existing.getExpiresAt().isAfter(Instant.now().plusSeconds(60));

                if (sameAmount && stillValid) {
                    return toQrResponse(existing);
                }
                retire(existing);
            }
        }

        int expiryMinutes = Math.max(MIN_EXPIRY_MINUTES, props.getLinkExpiryMinutes());
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(expiryMinutes));
        String referenceId = "ORD" + orderId + "-" + Instant.now().getEpochSecond();

        PaymentGatewayPort.GatewayLink link = gateway.createLink(new PaymentGatewayPort.GatewayLinkRequest(
                referenceId,
                amount,
                props.getCurrency(),
                "Bill for Order #" + orderId + " - " + props.getBusinessName(),
                order.getCustomerName(),
                order.getCustomerEmail(),
                expiresAt,
                Map.of("orderId", String.valueOf(orderId),
                        "table", order.getTableNumber() == null ? "" : order.getTableNumber())));

        Payment saved = paymentPort.save(Payment.builder()
                .orderId(orderId)
                .provider(PROVIDER)
                .providerLinkId(link.linkId())
                .referenceId(referenceId)
                .amount(amount)
                .currency(props.getCurrency())
                .status(PaymentStatus.CREATED)
                .shortUrl(link.shortUrl())
                .expiresAt(expiresAt)
                .createdBy(actorEmail)
                .build());

        log.info("[PAYMENT] QR created | orderId={} | paymentId={} | amount={} | link={} | by={}",
                orderId, saved.getId(), amount, link.linkId(), actorEmail);

        return toQrResponse(saved);
    }

    // ── Status (also syncs with Razorpay, so it works without webhooks) ─────

    @Override
    @Transactional
    public PaymentDto.StatusResponse getStatus(Long orderId) {
        Order order = orderPort.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));

        Payment payment = paymentPort.findLatestByOrderId(orderId).orElse(null);

        if (payment != null && payment.getStatus() == PaymentStatus.CREATED) {
            payment = syncWithGateway(payment);
            order = orderPort.findById(orderId).orElse(order);
        }

        return toStatusResponse(order, payment);
    }

    // ── Webhook ──────────────────────────────────────────────────────────────

    @Override
    @Transactional
    public void handleWebhook(String rawPayload, String signature) {
        gateway.parseWebhook(rawPayload, signature).ifPresent(event -> {
            Optional<Payment> found = paymentPort.findByProviderLinkId(event.linkId());
            if (found.isEmpty()) {
                log.warn("[PAYMENT] Webhook for unknown link | link={} | event={}", event.linkId(), event.type());
                return;
            }

            Payment payment = found.get();

            if (event.status() == PaymentStatus.PAID) {
                if (event.amountPaid() != null && event.amountPaid().compareTo(payment.getAmount()) != 0) {
                    log.error("[PAYMENT] Amount mismatch | link={} | expected={} | paid={}",
                            event.linkId(), payment.getAmount(), event.amountPaid());
                    return;
                }
                markPaid(payment, event.paymentId());
            } else if (payment.getStatus() == PaymentStatus.CREATED) {
                payment.setStatus(event.status());
                paymentPort.save(payment);
            }
        });
    }

    // ── Internals ────────────────────────────────────────────────────────────

    private Payment syncWithGateway(Payment payment) {
        PaymentGatewayPort.GatewayLink link;
        try {
            link = gateway.fetchLink(payment.getProviderLinkId());
        } catch (PaymentGatewayException ex) {
            log.warn("[PAYMENT] Sync skipped | paymentId={} | reason={}", payment.getId(), ex.getMessage());
            return payment;
        }

        if (link.status() == PaymentStatus.PAID) {
            return markPaid(payment, link.paymentId());
        }

        if ((link.status() == PaymentStatus.EXPIRED || link.status() == PaymentStatus.CANCELLED)
                && payment.getStatus() == PaymentStatus.CREATED) {
            payment.setStatus(link.status());
            return paymentPort.save(payment);
        }

        return payment;
    }

    private Payment markPaid(Payment payment, String providerPaymentId) {
        if (payment.getStatus() == PaymentStatus.PAID) return payment;

        payment.setStatus(PaymentStatus.PAID);
        payment.setPaidAt(Instant.now());
        payment.setProviderPaymentId(providerPaymentId);
        Payment saved = paymentPort.save(payment);

        orderPort.findById(saved.getOrderId()).ifPresent(order -> {
            if (order.getStatus() == OrderStatus.PAID) return;

            if (order.getStatus() == OrderStatus.CANCELLED) {
                log.error("[PAYMENT] Money received for a CANCELLED order | orderId={} | paymentId={} | refund required",
                        order.getId(), providerPaymentId);
                return;
            }

            order.setStatus(OrderStatus.PAID);
            orderPort.save(order);
            sendReceipt(order, saved);
        });

        log.info("[PAYMENT] PAID | orderId={} | razorpayPaymentId={} | amount={}",
                saved.getOrderId(), providerPaymentId, saved.getAmount());
        return saved;
    }

    /** Cancels an unpaid link we no longer want (amount changed or about to expire). */
    private void retire(Payment payment) {
        try {
            gateway.cancelLink(payment.getProviderLinkId());
        } catch (PaymentGatewayException ex) {
            log.warn("[PAYMENT] Could not cancel old link | paymentId={} | reason={}", payment.getId(), ex.getMessage());
        }
        boolean expired = payment.getExpiresAt() != null && payment.getExpiresAt().isBefore(Instant.now());
        payment.setStatus(expired ? PaymentStatus.EXPIRED : PaymentStatus.CANCELLED);
        paymentPort.save(payment);
    }

    private void sendReceipt(Order order, Payment payment) {
        if (order.getCustomerEmail() == null || order.getCustomerEmail().isBlank()) return;
        try {
            String html = "<div style='font-family:Arial,sans-serif;max-width:520px;margin:auto;padding:24px'>"
                    + "<h2 style='color:#2e7d32'>Payment Received</h2>"
                    + "<p>Thank you! We have received your payment for <strong>Order #" + order.getId() + "</strong>.</p>"
                    + "<p><strong>Amount paid:</strong> ₹" + payment.getAmount() + "</p>"
                    + "<p><strong>Payment ID:</strong> " + payment.getProviderPaymentId() + "</p>"
                    + "<p style='margin-top:24px;color:#888;font-size:12px'>" + props.getBusinessName() + "</p>"
                    + "</div>";
            emailService.sendHtmlEmail(order.getCustomerEmail(), "Payment received - Order #" + order.getId(), html);
        } catch (Exception ex) {
            log.warn("[PAYMENT] Receipt email failed | orderId={} | error={}", order.getId(), ex.getMessage());
        }
    }

    private PaymentDto.QrResponse toQrResponse(Payment p) {
        PaymentDto.QrResponse r = new PaymentDto.QrResponse();
        r.setPaymentId(p.getId());
        r.setOrderId(p.getOrderId());
        r.setAmount(p.getAmount());
        r.setCurrency(p.getCurrency());
        r.setPaymentUrl(p.getShortUrl());
        r.setExpiresAt(p.getExpiresAt());
        r.setStatus(p.getStatus());
        if (p.getStatus() == PaymentStatus.CREATED && p.getShortUrl() != null) {
            r.setQrImage(qrCodeGenerator.toDataUri(p.getShortUrl(), 320));
        }
        return r;
    }

    private PaymentDto.StatusResponse toStatusResponse(Order order, Payment p) {
        PaymentDto.StatusResponse r = new PaymentDto.StatusResponse();
        r.setOrderId(order.getId());
        r.setOrderStatus(order.getStatus());
        r.setPaid(order.getStatus() == OrderStatus.PAID);

        if (p != null) {
            r.setPaymentStatus(p.getStatus());
            r.setAmount(p.getAmount());
            r.setCurrency(p.getCurrency());
            r.setPaymentUrl(p.getShortUrl());
            r.setExpiresAt(p.getExpiresAt());
            r.setPaidAt(p.getPaidAt());
            r.setRazorpayPaymentId(p.getProviderPaymentId());
        } else {
            r.setAmount(order.getTotalAmount());
        }
        return r;
    }
}