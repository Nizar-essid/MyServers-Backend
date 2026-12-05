package com.myservers.backend.servers.services;

import java.math.BigDecimal;

/** Published when a purchase has been paid (consumed after the transaction commits). */
public record PurchaseCompletedEvent(Integer userId, String userEmail, Long purchaseId, BigDecimal amount) {
}
