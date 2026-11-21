package com.myservers.backend.servers.api;

import com.myservers.backend.servers.entities.CodeState;

/** Grouped stock: number of codes per server, duration, price and state (one query for the catalog). */
public record CodeStockRow(Long serverId, Integer durationMonths, Float price, CodeState state, Long count) {
}
