package edu.stocksim.marketdata.config;

import edu.stocksim.marketdata.publish.MarketDataPublisher;
import edu.stocksim.marketdata.source.FixtureStockApiClient;
import edu.stocksim.marketdata.source.HistoricalDataAdapter;
import edu.stocksim.marketdata.source.LiveDataAdapter;
import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.marketdata.source.PublicStockApiClient;
import edu.stocksim.marketdata.web.CapabilitiesController;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.failure.FailSessionRecoverer;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitMqPublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@Configuration
public class MarketDataConfig {

    private static final Logger log = LoggerFactory.getLogger(MarketDataConfig.class);

    // ----- RabbitMQ topology owned by this service -----

    @Bean
    TopicExchange tradingExchange() {
        return new TopicExchange(RabbitTopology.EXCHANGE, true, false);
    }

    @Bean
    Queue mdSessionQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_MD_SESSION).build();
    }

    @Bean
    Binding mdSessionBinding(Queue mdSessionQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(mdSessionQueue).to(tradingExchange).with(RabbitTopology.SESSION_STARTED);
    }

    @Bean
    Queue mdFailuresQueue() {
        return QueueBuilder.durable(RabbitTopology.Q_MD_FAILURES).build();
    }

    @Bean
    Binding mdFailuresBinding(Queue mdFailuresQueue, TopicExchange tradingExchange) {
        return BindingBuilder.bind(mdFailuresQueue).to(tradingExchange).with(RabbitTopology.SESSION_FAILED);
    }

    /** Used by Boot's RabbitTemplate and listener containers. */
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
        return new SessionFailureReporter(messagePublisher, "market-data-service");
    }

    /** Picked up by Boot's listener factory: used once a listener's retries are exhausted. */
    @Bean
    MessageRecoverer failSessionRecoverer(SessionFailureReporter sessionFailureReporter) {
        return new FailSessionRecoverer(sessionFailureReporter);
    }

    // ----- Adapter -----

    /**
     * The Adaptee: Alpaca by default; {@code market-data.source=fixture} serves the fixed
     * fixture bars instead (no API keys needed).
     */
    @Bean
    PublicStockApiClient publicStockApiClient(RestClient.Builder builder,
                                              @Value("${market-data.source:alpaca}") String source,
                                              @Value("${alpaca.base-url}") String baseUrl,
                                              @Value("${alpaca.key-id}") String keyId,
                                              @Value("${alpaca.secret-key}") String secretKey,
                                              @Value("${alpaca.feed}") String feed) {
        if (source.equalsIgnoreCase("fixture")) {
            log.info("Market data source: fixture bars (tickers AAA, BBB, CCC, DDD; 2024)");
            return new FixtureStockApiClient();
        }
        if (keyId.isBlank() || secretKey.isBlank()) {
            log.warn("ALPACA_KEY_ID / ALPACA_SECRET_KEY are not set; Alpaca calls will fail");
        }
        RestClient http = builder
                .baseUrl(baseUrl)
                .defaultHeader("APCA-API-KEY-ID", keyId)
                .defaultHeader("APCA-API-SECRET-KEY", secretKey)
                .build();
        return new PublicStockApiClient(http, feed);
    }

    @Bean
    Map<TradingMode, MarketDataSource> marketDataSources(PublicStockApiClient client) {
        return Map.of(
                TradingMode.HISTORICAL, new HistoricalDataAdapter(client),
                TradingMode.LIVE, new LiveDataAdapter(client));
    }

    @Bean
    CapabilitiesController capabilitiesController(Map<TradingMode, MarketDataSource> marketDataSources) {
        return new CapabilitiesController(marketDataSources);
    }

    // ----- Publisher -----

    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService marketDataScheduler() {
        return Executors.newScheduledThreadPool(4);
    }

    @Bean
    MarketDataPublisher marketDataPublisher(Map<TradingMode, MarketDataSource> marketDataSources,
                                            MessagePublisher messagePublisher,
                                            ScheduledExecutorService marketDataScheduler,
                                            SessionFailureReporter sessionFailureReporter) {
        return new MarketDataPublisher(marketDataSources, messagePublisher,
                marketDataScheduler, marketDataScheduler, Clock.systemUTC(), sessionFailureReporter);
    }
}
