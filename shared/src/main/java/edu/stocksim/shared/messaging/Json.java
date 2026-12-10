package edu.stocksim.shared.messaging;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;

/** One JSON setup for every service: ISO-8601 times, unknown fields ignored. */
public final class Json {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * Packages whose classes may be named in a message's {@code __TypeId__} header.
     * Spring AMQP matches these EXACTLY (sub-packages are not included), so every package
     * that holds a message payload must be listed. MessageConverterTest round-trips each
     * payload type through the header path to catch a missing one.
     */
    static final String[] TRUSTED_PACKAGES = {
            "edu.stocksim.shared.domain",     // SessionConfig, Trade
            "edu.stocksim.shared.messages",   // BarMessage, OrderMessage, PriceProcessedMessage, CandidatesMessage, SessionFailedMessage
    };

    private Json() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    /**
     * JSON converter for RabbitTemplate and listeners. The payload type is taken from the
     * listener method's parameter, not from the sender's type header.
     */
    public static MessageConverter messageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter(MAPPER);
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.INFERRED);
        typeMapper.setTrustedPackages(TRUSTED_PACKAGES);
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    /** Reads a message body as {@code type}, independent of type headers. */
    public static <T> T read(byte[] body, Class<T> type) {
        try {
            return MAPPER.readValue(body, type);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Cannot read " + type.getSimpleName(), e);
        }
    }
}
