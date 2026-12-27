package com.example.demo.adapter.persistence;

import com.example.demo.config.RazorPayProperties;
import com.example.demo.domain.model.enums.PaymentStatus;
import com.example.demo.domain.port.PaymentGatewayPort;
import com.example.demo.exception.PaymentGatewayException;
import com.razorpay.PaymentLink;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import lombok.RequiredArgsConstructor;
import org.json.JSONArray;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class RazorpayGatewayAdapter implements PaymentGatewayPort {
    private static final Logger log = LoggerFactory.getLogger(RazorpayGatewayAdapter.class);

    private final RazorPayProperties props;
    private volatile RazorpayClient client;

    // ── Create ───────────────────────────────────────────────────────────────

    @Override
    public GatewayLink createLink(GatewayLinkRequest r) {
        try {
            JSONObject body = new JSONObject();
            body.put("amount", toPaise(r.amount()));
            body.put("currency", r.currency());
            body.put("accept_partial", false);
            body.put("reference_id", r.referenceId());
            body.put("description", r.description());
            body.put("expire_by", r.expiresAt().getEpochSecond());
            body.put("reminder_enable", false);

            JSONObject notify = new JSONObject();
            notify.put("sms", false);
            notify.put("email", false);
            body.put("notify", notify);

            JSONObject customer = new JSONObject();
            if (hasText(r.customerName())) customer.put("name", r.customerName());
            if (hasText(r.customerEmail()) && r.customerEmail().contains("@")) {
                customer.put("email", r.customerEmail());
            }
            if (customer.length() > 0) body.put("customer", customer);

            JSONObject notes = new JSONObject();
            r.notes().forEach((k, v) -> notes.put(k, v));
            body.put("notes", notes);

            PaymentLink link = client().paymentLink.create(body);
            return toGatewayLink(link.toJson());

        } catch (RazorpayException ex) {
            log.error("[RAZORPAY] Create payment link failed | ref={} | error={}", r.referenceId(), ex.getMessage());
            throw new PaymentGatewayException("Could not create the payment QR: " + ex.getMessage());
        }
    }

    // ── Fetch / Cancel ───────────────────────────────────────────────────────

    @Override
    public GatewayLink fetchLink(String linkId) {
        try {
            PaymentLink link = client().paymentLink.fetch(linkId);
            return toGatewayLink(link.toJson());
        } catch (RazorpayException ex) {
            log.warn("[RAZORPAY] Fetch payment link failed | id={} | error={}", linkId, ex.getMessage());
            throw new PaymentGatewayException("Could not fetch payment status: " + ex.getMessage());
        }
    }

    @Override
    public void cancelLink(String linkId) {
        try {
            client().paymentLink.cancel(linkId);
        } catch (RazorpayException ex) {
            log.warn("[RAZORPAY] Cancel payment link failed | id={} | error={}", linkId, ex.getMessage());
            throw new PaymentGatewayException("Could not cancel payment link: " + ex.getMessage());
        }
    }

    // ── Webhook ──────────────────────────────────────────────────────────────

    @Override
    public Optional<GatewayEvent> parseWebhook(String payload, String signature) {
        if (!verifySignature(payload, signature)) {
            throw new PaymentGatewayException("Invalid webhook signature");
        }

        JSONObject root = new JSONObject(payload);
        String event = root.optString("event", "");
        JSONObject data = root.optJSONObject("payload");
        if (data == null) return Optional.empty();

        JSONObject linkEntity = entityOf(data, "payment_link");
        if (linkEntity == null) return Optional.empty();

        String linkId = linkEntity.optString("id", null);
        if (linkId == null) return Optional.empty();

        PaymentStatus status = switch (event) {
            case "payment_link.paid" -> PaymentStatus.PAID;
            case "payment_link.expired" -> PaymentStatus.EXPIRED;
            case "payment_link.cancelled" -> PaymentStatus.CANCELLED;
            default -> null;
        };
        if (status == null) return Optional.empty();

        JSONObject paymentEntity = entityOf(data, "payment");
        String paymentId = paymentEntity == null ? null : paymentEntity.optString("id", null);

        BigDecimal amountPaid = null;
        if (status == PaymentStatus.PAID && linkEntity.has("amount_paid")) {
            amountPaid = BigDecimal.valueOf(linkEntity.getLong("amount_paid"), 2);
        }

        return Optional.of(new GatewayEvent(event, linkId, paymentId, amountPaid, status));
    }

    private boolean verifySignature(String payload, String signature) {
        String secret = props.getWebhook().getSecret();
        if (payload == null || !hasText(secret) || !hasText(signature)) return false;
        try {
            return Utils.verifyWebhookSignature(payload, signature, secret);
        } catch (RazorpayException ex) {
            return false;
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private GatewayLink toGatewayLink(JSONObject json) {
        return new GatewayLink(
                json.getString("id"),
                json.optString("short_url", null),
                mapStatus(json.optString("status", "created")),
                extractPaymentId(json));
    }

    private PaymentStatus mapStatus(String razorpayStatus) {
        return switch (razorpayStatus) {
            case "paid" -> PaymentStatus.PAID;
            case "expired" -> PaymentStatus.EXPIRED;
            case "cancelled" -> PaymentStatus.CANCELLED;
            default -> PaymentStatus.CREATED;
        };
    }

    private String extractPaymentId(JSONObject json) {
        Object payments = json.opt("payments");
        JSONObject found = null;

        if (payments instanceof JSONArray arr) {
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject p = arr.optJSONObject(i);
                if (p != null && hasText(p.optString("payment_id", null))) {
                    found = p;
                    break;
                }
            }
        } else if (payments instanceof JSONObject obj) {
            found = obj;
        }

        return found == null ? null : found.optString("payment_id", null);
    }

    private JSONObject entityOf(JSONObject data, String key) {
        JSONObject wrapper = data.optJSONObject(key);
        return wrapper == null ? null : wrapper.optJSONObject("entity");
    }

    private long toPaise(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    private boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private RazorpayClient client() throws RazorpayException {
        RazorpayClient c = client;
        if (c == null) {
            synchronized (this) {
                c = client;
                if (c == null) {
                    String key = props.getApi().getKey();
                    String secret = props.getApi().getSecret();
                    if (!hasText(key) || !hasText(secret)) {
                        throw new PaymentGatewayException(
                                "Razorpay keys are not configured (razorpay.api.key / razorpay.api.secret)");
                    }
                    c = new RazorpayClient(key, secret);
                    client = c;
                    log.info("[RAZORPAY] Client initialised in {} mode",
                            key.startsWith("rzp_test_") ? "TEST" : "LIVE");
                }
            }
        }
        return c;
    }
}