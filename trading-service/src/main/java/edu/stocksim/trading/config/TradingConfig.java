package edu.stocksim.trading.config;

import edu.stocksim.shared.failure.FailSessionRecoverer;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitMqPublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.trading.engine.StrategyFactory;
import edu.stocksim.trading.engine.TradingEngine;
import edu.stocksim.trading.engine.TradingEngineRegistry;
import edu.stocksim.trading.rules.RuleFactory;
import edu.stocksim.trading.screening.ScreenerFactory;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Trading Service wiring. Three consumers, each with its own container and channel:
 * <ul>
 *   <li>{@code trading.bars}: BarFeed, prefetch 1, MANUAL ack, one consumer. An unacked bar
 *       stops RabbitMQ from sending the next one.</li>
 *   <li>{@code trading.results}, {@code trading.session} and {@code trading.failures}:
 *       {@code @RabbitListener}s on the registry, so they keep running while a bar is held.</li>
 * </ul>
 * A listener that still fails after its retries fails the message's session
 * ({@link FailSessionRecoverer}) instead of being dropped or redelivered forever.
 */
@Configuration
public class TradingConfig {

    // ----- topology owned by this service -----

    @Bean
    TopicExchange tradingExchange() {
        return new TopicExchange(RabbitTopology.EXCHANGE, true, false);
    }

    @Bean
    Queue tradingSessionQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_TRADING_SESSION).build();
    }

    @Bean
    Queue tradingBarsQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_TRADING_BARS).build();
    }

    @Bean
    Queue tradingResultsQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_TRADING_RESULTS).build();
    }

    @Bean
    Queue tradingFailuresQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_TRADING_FAILURES).build();
    }

    @Bean
    Binding tradingFailuresBinding(Queue tradingFailuresQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(tradingFailuresQueue).to(tradingExchange).with(RabbitTopology.SESSION_FAILED);
    }

    @Bean
    Binding tradingSessionBinding(Queue tradingSessionQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(tradingSessionQueue).to(tradingExchange).with(RabbitTopology.SESSION_STARTED);
    }

    @Bean
    Binding tradingBarsBinding(Queue tradingBarsQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(tradingBarsQueue).to(tradingExchange).with(RabbitTopology.MARKET_BARS);
    }

    @Bean
    Binding tradingResultsBinding(Queue tradingResultsQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(tradingResultsQueue).to(tradingExchange).with(RabbitTopology.TRADE_RESULT);
    }

    @Bean
    MessageConverter jsonMessageConverter() {
        return Json.messageConverter();
    }

    @Bean
    MessagePublisher messagePublisher(RabbitTemplate template) {
        return new RabbitMqPublisher(template);
    }

    @Bean
    SessionFailureReporter sessionFailureReporter(MessagePublisher messagePublisher) {
        return new SessionFailureReporter(messagePublisher, "trading-service");
    }

    /** Picked up by Boot's listener factory: used once a listener's retries are exhausted. */
    @Bean
    MessageRecoverer failSessionRecoverer(SessionFailureReporter sessionFailureReporter) {
        return new FailSessionRecoverer(sessionFailureReporter);
    }

    // ----- engine -----

    @Bean
    BarFeed barFeed() {
        return new BarFeed();
    }

    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService tradingScheduler() {
        return Executors.newSingleThreadScheduledExecutor();
    }

    @Bean
    TradingEngineRegistry tradingEngineRegistry(BarFeed barFeed, MessagePublisher messagePublisher,
                                                ScheduledExecutorService tradingScheduler,
                                                SessionFailureReporter sessionFailureReporter,
                                                @Value("${trading.buy-fraction}") double buyFraction,
                                                @Value("${trading.rescreen-every}") int rescreenEvery,
                                                @Value("${trading.orphan-timeout:60s}") Duration orphanTimeout) {
        ScreenerFactory screeners = new ScreenerFactory();
        StrategyFactory strategies = new StrategyFactory(new RuleFactory());
        return new TradingEngineRegistry(barFeed,
                () -> new TradingEngine(barFeed, messagePublisher, screeners, strategies, buyFraction, rescreenEvery),
                tradingScheduler, orphanTimeout, sessionFailureReporter);
    }

    /**
     * The bar consumer: one bar at a time, acked only by BarFeed. Takes the registry as a
     * parameter so the registry has subscribed to the feed before the first bar can arrive.
     */
    @Bean
    SimpleMessageListenerContainer barListenerContainer(ConnectionFactory connectionFactory, BarFeed barFeed,
                                                        TradingEngineRegistry registry) {
        SimpleMessageListenerContainer c = new SimpleMessageListenerContainer(connectionFactory);
        c.setQueueNames(RabbitTopology.Q_TRADING_BARS);
        c.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        c.setPrefetchCount(1);
        c.setConcurrentConsumers(1);
        c.setMaxConcurrentConsumers(1);
        c.setMessageListener(barFeed);
        return c;
    }
}
