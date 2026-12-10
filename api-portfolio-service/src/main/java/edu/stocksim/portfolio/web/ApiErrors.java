package edu.stocksim.portfolio.web;

import edu.stocksim.portfolio.marketdata.MarketDataUnavailableException;
import edu.stocksim.portfolio.session.InvalidSessionException;
import edu.stocksim.portfolio.session.SessionNotFoundException;
import edu.stocksim.portfolio.session.SessionStartFailedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** Errors as {@code {"error": "..."}} with the right status. */
@RestControllerAdvice
public class ApiErrors {

    @ExceptionHandler(InvalidSessionException.class)
    ResponseEntity<Map<String, String>> invalid(InvalidSessionException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        Throwable root = e.getMostSpecificCause();
        return error(HttpStatus.BAD_REQUEST, "malformed request: " + root.getMessage());
    }

    @ExceptionHandler(SessionNotFoundException.class)
    ResponseEntity<Map<String, String>> notFound(SessionNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(MarketDataUnavailableException.class)
    ResponseEntity<Map<String, String>> unavailable(MarketDataUnavailableException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(SessionStartFailedException.class)
    ResponseEntity<Map<String, String>> notStarted(SessionStartFailedException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message == null ? status.getReasonPhrase() : message));
    }
}
