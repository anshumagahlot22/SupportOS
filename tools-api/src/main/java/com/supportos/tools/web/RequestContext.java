package com.supportos.tools.web;

import com.supportos.common.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.lang.annotation.Annotation;
import java.util.LinkedHashMap;
import java.util.Map;

/** Helpers the aspects use to read the current HTTP request, caller and arguments. */
public final class RequestContext {

    private RequestContext() {
    }

    public static HttpServletRequest current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        throw new IllegalStateException("No current HTTP request");
    }

    public static AuthenticatedUser user() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        throw new IllegalStateException("No authenticated user");
    }

    public static AuthenticatedUser userOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthenticatedUser user ? user : null;
    }

    /** The @RequestBody argument, or null when the method has none. */
    public static Object bodyArguments(ProceedingJoinPoint pjp) {
        Annotation[][] annotations = ((MethodSignature) pjp.getSignature()).getMethod().getParameterAnnotations();
        Object[] args = pjp.getArgs();
        for (int i = 0; i < args.length; i++) {
            for (Annotation a : annotations[i]) {
                if (a instanceof RequestBody) {
                    return args[i];
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, String> pathVariables() {
        Object vars = current().getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        return vars instanceof Map<?, ?> m ? new LinkedHashMap<>((Map<String, String>) m) : Map.of();
    }
}
