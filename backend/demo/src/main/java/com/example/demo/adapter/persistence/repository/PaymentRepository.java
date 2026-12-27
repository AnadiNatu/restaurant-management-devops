package com.example.demo.adapter.persistence.repository;

import com.example.demo.adapter.persistence.entity.PaymentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<PaymentEntity , Long> {
    Optional<PaymentEntity> findFirstByOrderIdOrderByIdDesc(Long orderId);

    Optional<PaymentEntity> findByProviderLinkId(String providerLinkId);
}