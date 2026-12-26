package com.mushroom.expense.security;

import com.mushroom.expense.entity.ApiToken;
import com.mushroom.expense.entity.ApiTokenScope;
import com.mushroom.expense.entity.User;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class ApiTokenAuthentication extends AbstractAuthenticationToken {

    private final ApiToken apiToken;

    public ApiTokenAuthentication(ApiToken apiToken) {
        super(buildAuthorities(apiToken));
        this.apiToken = apiToken;
        setAuthenticated(true);
    }

    private static Collection<? extends GrantedAuthority> buildAuthorities(ApiToken token) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        if (token.getUser() != null && token.getUser().getRole() != null) {
            authorities.add(new SimpleGrantedAuthority(token.getUser().getRole()));
        }
        for (ApiTokenScope scope : token.getScopes()) {
            authorities.add(new SimpleGrantedAuthority("SCOPE_" + scope.name()));
        }
        return authorities;
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public ApiToken getPrincipal() {
        return apiToken;
    }

    public ApiToken getApiToken() {
        return apiToken;
    }

    public User getBoundUser() {
        return apiToken.getUser();
    }

    @Override
    public String getName() {
        return apiToken.getUser() != null ? apiToken.getUser().getUsername() : apiToken.getTokenPrefix();
    }
}
