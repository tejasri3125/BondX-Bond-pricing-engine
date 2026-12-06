package com.bondx.api;

import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.error.PricingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Maps failures to a single JSON error shape: {@code {status, error, message, violations[]}}.
 * 400 = invalid input (every violation listed), 422 = valid input without a solution, 413 = upload too large,
 * 500 = unexpected (logged with stack trace server-side, never exposed to the client).
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    public record ErrorBody(int status, String error, String message, List<InvalidInputException.Violation> violations) {
    }

    @ExceptionHandler(InvalidInputException.class)
    ResponseEntity<ErrorBody> invalid(InvalidInputException e) {
        return body(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage(), e.violations());
    }

    @ExceptionHandler(PricingException.class)
    ResponseEntity<ErrorBody> pricing(PricingException e) {
        return body(HttpStatus.UNPROCESSABLE_ENTITY, "NO_SOLUTION", e.getMessage(), List.of());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> unreadable(HttpMessageNotReadableException e) {
        Throwable cause = e.getCause();
        String msg = "malformed JSON request body";
        String field = "body";
        if (cause instanceof UnrecognizedPropertyException u) {
            field = path(u);
            msg = "unknown property '" + u.getPropertyName() + "'";
        } else if (cause instanceof InvalidFormatException f) {
            field = path(f);
            if (f.getTargetType() != null && f.getTargetType().isEnum()) {
                msg = "'" + f.getValue() + "' is not one of " + Arrays.stream(f.getTargetType().getEnumConstants())
                        .map(Object::toString).collect(Collectors.joining(", ", "[", "]"));
            } else {
                msg = "invalid value '" + f.getValue() + "' for type " + (f.getTargetType() == null ? "?"
                        : f.getTargetType().getSimpleName());
            }
        } else if (cause instanceof JsonMappingException m) {
            field = path(m);
            msg = m.getOriginalMessage();
        }
        return body(HttpStatus.BAD_REQUEST, "INVALID_INPUT", field + ": " + msg,
                List.of(new InvalidInputException.Violation(field, msg)));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class,
            MultipartException.class, IllegalArgumentException.class})
    ResponseEntity<ErrorBody> badRequest(Exception e) {
        if (e instanceof MaxUploadSizeExceededException) {
            return body(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "upload exceeds 25 MB", List.of());
        }
        return body(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage(), List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> mediaType(HttpMediaTypeNotSupportedException e) {
        return body(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", e.getMessage(), List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorBody> method(HttpRequestMethodNotSupportedException e) {
        return body(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", e.getMessage(), List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorBody> notFound(NoResourceFoundException e) {
        return body(HttpStatus.NOT_FOUND, "NOT_FOUND", "no such resource: /" + e.getResourcePath(), List.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception e) {
        log.error("unexpected error", e);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "internal error", List.of());
    }

    private static String path(JsonMappingException e) {
        return e.getPath().stream()
                .map(r -> r.getFieldName() != null ? r.getFieldName() : "[" + r.getIndex() + "]")
                .collect(Collectors.joining(".")).replace(".[", "[");
    }

    private static ResponseEntity<ErrorBody> body(HttpStatus s, String code, String msg,
                                                  List<InvalidInputException.Violation> v) {
        return ResponseEntity.status(s).body(new ErrorBody(s.value(), code, msg, v));
    }
}
