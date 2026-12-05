package com.myservers.backend.servers.services;

/** An administrator approved or rejected an on-demand request (published inside the transaction). */
public record OnDemandDecidedEvent(Long requestId, Integer customerId, String serverName, boolean approved,
                                   java.math.BigDecimal refunded, String notes) {
}
