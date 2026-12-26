package com.mushroom.expense.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Entity
@Table(name = "api_tokens")
public class ApiToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "token_prefix", nullable = false, length = 20)
    private String tokenPrefix;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private User createdBy;

    @Column(name = "scopes", nullable = false, length = 255)
    private String scopesRaw;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Column(nullable = false)
    private boolean revoked = false;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    public ApiToken() {
    }

    public Set<ApiTokenScope> getScopes() {
        if (scopesRaw == null || scopesRaw.isBlank()) {
            return EnumSet.noneOf(ApiTokenScope.class);
        }
        EnumSet<ApiTokenScope> result = EnumSet.noneOf(ApiTokenScope.class);
        for (String part : scopesRaw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(ApiTokenScope.valueOf(trimmed));
            }
        }
        return result;
    }

    public void setScopes(Collection<ApiTokenScope> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            this.scopesRaw = "";
            return;
        }
        EnumSet<ApiTokenScope> ordered = EnumSet.copyOf(scopes);
        this.scopesRaw = ordered.stream()
                .map(Enum::name)
                .collect(Collectors.joining(","));
    }

    public boolean hasScope(ApiTokenScope scope) {
        return scope != null && getScopes().contains(scope);
    }

    public boolean isExpired(LocalDateTime now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    public boolean isExpired() {
        return isExpired(LocalDateTime.now());
    }

    public boolean isActive(LocalDateTime now) {
        return !revoked && !isExpired(now) && user != null && user.isEnabled();
    }

    public boolean isActive() {
        return isActive(LocalDateTime.now());
    }

    public String getStatusLabel() {
        if (revoked) {
            return "Revoked";
        }
        if (isExpired()) {
            return "Expired";
        }
        if (user == null || !user.isEnabled()) {
            return "User Disabled";
        }
        return "Active";
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getTokenPrefix() {
        return tokenPrefix;
    }

    public void setTokenPrefix(String tokenPrefix) {
        this.tokenPrefix = tokenPrefix;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public void setTokenHash(String tokenHash) {
        this.tokenHash = tokenHash;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(User createdBy) {
        this.createdBy = createdBy;
    }

    public String getScopesRaw() {
        return scopesRaw;
    }

    public void setScopesRaw(String scopesRaw) {
        this.scopesRaw = scopesRaw;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(LocalDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public LocalDateTime getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(LocalDateTime lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }

    public boolean isRevoked() {
        return revoked;
    }

    public void setRevoked(boolean revoked) {
        this.revoked = revoked;
    }

    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(LocalDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }
}
