package com.myservers.backend.servers.services;

/** Published when a purchase has been paid (consumed after the transaction commits). */
public record PurchaseCompletedEvent(Integer userId, String userEmail, Long purchaseId, double amount) {
}
