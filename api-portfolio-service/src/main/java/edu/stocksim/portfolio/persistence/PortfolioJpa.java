package edu.stocksim.portfolio.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

interface PortfolioJpa extends JpaRepository<PortfolioEntity, String> {
}
