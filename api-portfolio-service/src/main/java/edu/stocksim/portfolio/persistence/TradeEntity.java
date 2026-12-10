package edu.stocksim.portfolio.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "trades")
public class TradeEntity {

    @Id
    @Column(name = "trade_id", length = 64)
    String tradeId;

    @Column(name = "session_id", nullable = false, length = 64)
    String sessionId;

    @Column(name = "order_id", nullable = false, unique = true)
    String orderId;

    @Column(name = "side", nullable = false, length = 8)
    String side;

    @Column(name = "ticker", nullable = false, length = 16)
    String ticker;

    @Column(name = "quantity", nullable = false)
    int quantity;

    @Column(name = "price", nullable = false)
    double price;

    @Column(name = "sim_time")
    Instant simTime;

    @Column(name = "status", nullable = false, length = 16)
    String status;

    @Column(name = "cash_after", nullable = false)
    double cashAfter;

    @Column(name = "executed_at", nullable = false)
    Instant executedAt;

    protected TradeEntity() {
    }
}
