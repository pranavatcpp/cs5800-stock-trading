package edu.stocksim.portfolio.config;

import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.portfolio.marketdata.MarketDataClient;
import edu.stocksim.portfolio.order.OrderExecutor;
import edu.stocksim.portfolio.order.TradeLogger;
import edu.stocksim.portfolio.order.TradeResultPublisher;
import edu.stocksim.portfolio.session.CandidateStore;
import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.session.SessionFailures;
import edu.stocksim.portfolio.session.SessionService;
import edu.stocksim.shared.failure.FailSessionRecoverer;
import edu.stocksim.shared.failure.SessionFailureReporter;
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
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestClient;

import java.time.Clock;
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
    Queue portfolioFailuresQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_PORTFOLIO_FAILURES).build();
    }

    @Bean
    Binding failuresBinding(Queue portfolioFailuresQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(portfolioFailuresQueue).to(tradingExchange).with(RabbitTopology.SESSION_FAILED);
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

    // ----- failures: stored on the session (for the dashboard) and published to the others -----

    @Bean
    SessionFailures sessionFailures(PortfolioRepository portfolios, TransactionOperations transactionTemplate) {
        return new SessionFailures(portfolios, transactionTemplate);
    }

    /** Records the failure here first, so it is shown even if the broker is what failed. */
    @Bean
    SessionFailureReporter sessionFailureReporter(MessagePublisher messagePublisher, SessionFailures sessionFailures) {
        return new SessionFailureReporter(messagePublisher, "api-portfolio-service", Clock.systemUTC(),
                sessionFailures::record);
    }

    /**
     * Picked up by Boot's listener factory: once an order (or price) has failed every retry,
     * its session is failed, which also releases the bar Trading holds while it waits.
     */
    @Bean
    MessageRecoverer failSessionRecoverer(SessionFailureReporter sessionFailureReporter) {
        return new FailSessionRecoverer(sessionFailureReporter);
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
                                  MessagePublisher messagePublisher, TransactionOperations transactionTemplate,
                                  SessionFailureReporter sessionFailureReporter) {
        return new SessionService(portfolios, marketDataClient, messagePublisher, transactionTemplate,
                sessionFailureReporter);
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
