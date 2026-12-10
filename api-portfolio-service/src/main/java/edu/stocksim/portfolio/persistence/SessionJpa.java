package edu.stocksim.portfolio.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

interface SessionJpa extends JpaRepository<SessionEntity, String> {
}
