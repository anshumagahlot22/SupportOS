package com.supportos.ticket.chat;

import com.supportos.common.security.AuthenticatedUser;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

/** WebSocket session identity. getName() is the user id so /user/queue/** routes per user. */
public class StompPrincipal extends UsernamePasswordAuthenticationToken {

    public StompPrincipal(AuthenticatedUser user) {
        super(user, null, List.of(new SimpleGrantedAuthority(user.role().authority())));
    }

    public AuthenticatedUser user() {
        return (AuthenticatedUser) getPrincipal();
    }

    @Override
    public String getName() {
        return user().userId().toString();
    }
}
