package edu.stocksim.portfolio.config;

import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.portfolio.marketdata.MarketDataClient;
import edu.stocksim.portfolio.order.OrderExecutor;
import edu.stocksim.portfolio.order.TradeLogger;
import edu.stocksim.portfolio.order.TradeResultPublisher;
import edu.stocksim.portfolio.session.CandidateStore;
import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.session.SessionService;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitMqPublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class ApiPortfolioConfig {

    // ----- topology owned by this service -----

    @Bean
    TopicExchange tradingExchange() {
        return new TopicExchange(RabbitTopology.EXCHANGE, true, false);
    }

    /** Bound to BOTH trade.orders and price.processed, so a bar's price follows its orders. */
    @Bean
    Queue portfolioOrdersQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_PORTFOLIO_ORDERS).build();
    }

    @Bean
    Queue portfolioCandidatesQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_PORTFOLIO_CANDIDATES).build();
    }

    @Bean
    Binding ordersBinding(Queue portfolioOrdersQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(portfolioOrdersQueue).to(tradingExchange).with(RabbitTopology.TRADE_ORDERS);
    }

    @Bean
    Binding pricesBinding(Queue portfolioOrdersQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(portfolioOrdersQueue).to(tradingExchange).with(RabbitTopology.PRICE_PROCESSED);
    }

    @Bean
    Binding candidatesBinding(Queue portfolioCandidatesQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(portfolioCandidatesQueue).to(tradingExchange).with(RabbitTopology.SCREENING_CANDIDATES);
    }

    @Bean
    MessageConverter jsonMessageConverter() {
        return Json.messageConverter();
    }

    @Bean
    MessagePublisher messagePublisher(RabbitTemplate template) {
        return new RabbitMqPublisher(template);
    }

    // ----- services -----

    @Bean
    MarketDataClient marketDataClient(RestClient.Builder builder, @Value("${market-data.base-url}") String baseUrl) {
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(Duration.ofSeconds(3));
        timeouts.setReadTimeout(Duration.ofSeconds(10));
        return new MarketDataClient(builder.baseUrl(baseUrl).requestFactory(timeouts).build());
    }

    @Bean
    SessionService sessionService(PortfolioRepository portfolios, MarketDataClient marketDataClient,
                                  MessagePublisher messagePublisher, TransactionOperations transactionTemplate) {
        return new SessionService(portfolios, marketDataClient, messagePublisher, transactionTemplate);
    }

    @Bean
    PerformanceTracker performanceTracker(PortfolioRepository portfolios) {
        return new PerformanceTracker(portfolios);
    }

    @Bean
    CandidateStore candidateStore() {
        return new CandidateStore();
    }

    @Bean
    OrderExecutor orderExecutor(PortfolioRepository portfolios, TradeRepository trades,
                                PerformanceTracker performanceTracker, TransactionOperations transactionTemplate,
                                MessagePublisher messagePublisher) {
        OrderExecutor executor = new OrderExecutor(portfolios, trades, performanceTracker, transactionTemplate);
        executor.addObserver(new TradeResultPublisher(messagePublisher));
        executor.addObserver(new TradeLogger());
        return executor;
    }
}
