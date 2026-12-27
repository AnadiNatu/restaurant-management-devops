package com.example.demo.exception;

public class PaymentGatewayException extends InvalidOperationException {

    public PaymentGatewayException(String reason) {
        super("paymentGateway", reason);
    }
}
