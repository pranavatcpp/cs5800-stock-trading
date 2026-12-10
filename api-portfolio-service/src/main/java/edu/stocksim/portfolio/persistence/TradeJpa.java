package edu.stocksim.portfolio.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

interface TradeJpa extends JpaRepository<TradeEntity, String> {

    Optional<TradeEntity> findByOrderId(String orderId);

    List<TradeEntity> findBySessionIdOrderBySimTimeAscExecutedAtAsc(String sessionId);
}
