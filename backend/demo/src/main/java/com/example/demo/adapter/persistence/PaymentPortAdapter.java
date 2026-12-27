package com.example.demo.adapter.persistence;

import com.example.demo.adapter.persistence.mapper.PaymentMapper;
import com.example.demo.adapter.persistence.repository.PaymentRepository;
import com.example.demo.domain.model.Payment;
import com.example.demo.domain.port.PaymentPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@RequiredArgsConstructor
public class PaymentPortAdapter implements PaymentPort {
    private final PaymentRepository repository;
    private final PaymentMapper mapper;

    @Override
    public Payment save(Payment payment) {
        return mapper.toDomain(repository.save(mapper.toEntity(payment)));
    }

    @Override
    public Optional<Payment> findLatestByOrderId(Long orderId) {
        return repository.findFirstByOrderIdOrderByIdDesc(orderId).map(mapper::toDomain);
    }

    @Override
    public Optional<Payment> findByProviderLinkId(String providerLinkId) {
        return repository.findByProviderLinkId(providerLinkId).map(mapper::toDomain);
    }
}