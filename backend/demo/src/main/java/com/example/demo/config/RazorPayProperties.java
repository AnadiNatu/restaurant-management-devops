package com.example.demo.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "razorpay")
public class RazorPayProperties {
    private Api api = new Api();
    private Webhook webhook = new Webhook();
    private String currency = "INR";
    private int linkExpiryMinutes = 30;
    private String businessName = "Restaurant";

    @Data
    public static class Api {
        private String key;
        private String secret;
    }

    @Data
    public static class Webhook {
        private String secret;
    }
}