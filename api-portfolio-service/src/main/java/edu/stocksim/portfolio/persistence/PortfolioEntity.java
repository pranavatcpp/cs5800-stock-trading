package edu.stocksim.portfolio.persistence;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;

import java.util.LinkedHashMap;
import java.util.Map;

@Entity
@Table(name = "portfolios")
public class PortfolioEntity {

    @Id
    @Column(name = "session_id", length = 64)
    String sessionId;

    @Column(name = "cash", nullable = false)
    double cash;

    @Column(name = "realized_pnl", nullable = false)
    double realizedPnl;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "positions", joinColumns = @JoinColumn(name = "session_id"))
    @MapKeyColumn(name = "ticker", length = 16)
    Map<String, PositionValue> positions = new LinkedHashMap<>();

    protected PortfolioEntity() {
    }

    PortfolioEntity(String sessionId) {
        this.sessionId = sessionId;
    }

    @Embeddable
    public static class PositionValue {

        @Column(name = "quantity", nullable = false)
        int quantity;

        @Column(name = "avg_cost", nullable = false)
        double avgCost;

        protected PositionValue() {
        }

        PositionValue(int quantity, double avgCost) {
            this.quantity = quantity;
            this.avgCost = avgCost;
        }
    }
}
