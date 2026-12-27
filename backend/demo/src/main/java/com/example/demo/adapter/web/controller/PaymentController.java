package com.example.demo.adapter.web.controller;


import com.example.demo.adapter.security.RestaurantUserDetails;
import com.example.demo.adapter.web.dto.PaymentDto;
import com.example.demo.adapter.web.service.ActivityLogService;
import com.example.demo.adapter.web.service.PaymentService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;
    private final ActivityLogService activityLogService;

    @PostMapping("/orders/{orderId}/qr")
    public ResponseEntity<PaymentDto.QrResponse> createQr(
            @PathVariable Long orderId,
            @AuthenticationPrincipal RestaurantUserDetails principal,
            HttpServletRequest httpRequest) {

        String actor = principal.getUsername();
        PaymentDto.QrResponse response = paymentService.createQr(orderId, actor);
        activityLogService.log(actor, principal.getUser().getRole(),
                "GENERATE_PAYMENT_QR", "ORDER", String.valueOf(orderId),
                "Payment QR generated | amount=₹" + response.getAmount(), httpRequest);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/orders/{orderId}/status")
    public ResponseEntity<PaymentDto.StatusResponse> getStatus(@PathVariable Long orderId) {
        return ResponseEntity.ok(paymentService.getStatus(orderId));
    }

    /** Public endpoint called by Razorpay. Authenticity is enforced via X-Razorpay-Signature. */
    @PostMapping("/webhook")
    public ResponseEntity<String> webhook(
            @RequestBody String payload,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature) {

        paymentService.handleWebhook(payload, signature);
        return ResponseEntity.ok("OK");
    }
}