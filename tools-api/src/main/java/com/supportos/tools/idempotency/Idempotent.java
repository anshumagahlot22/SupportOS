package com.supportos.tools.idempotency;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method that returns ResponseEntity as idempotent. Callers must send an
 * Idempotency-Key header; a retry with the same key and body gets the first response back
 * instead of running the action again.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {
}
