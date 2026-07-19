package com.resume.procurement;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ExceptionHandler {
    @org.springframework.web.bind.annotation.ExceptionHandler(ApiException.class)
    ResponseEntity<Api<?>> api(ApiException e) {
        return ResponseEntity.status(e.status).body(new Api<>(e.status.value(), e.getMessage(), null));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Api<?>> conflict(DataIntegrityViolationException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Api<>(409, "数据不存在、已重复或违反约束", null));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(Exception.class)
    ResponseEntity<Api<?>> unexpected(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new Api<>(400, e.getMessage(), null));
    }
}

class ApiException extends RuntimeException {
    final HttpStatus status;
    ApiException(HttpStatus status, String message) { super(message); this.status = status; }
    static ApiException bad(String message) { return new ApiException(HttpStatus.BAD_REQUEST, message); }
    static ApiException forbidden(String message) { return new ApiException(HttpStatus.FORBIDDEN, message); }
    static ApiException notFound(String message) { return new ApiException(HttpStatus.NOT_FOUND, message); }
    static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT, message); }
}
