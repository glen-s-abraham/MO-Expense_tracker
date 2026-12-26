package com.mushroom.expense.service;

import com.mushroom.expense.entity.ApiToken;
import com.mushroom.expense.entity.ApiTokenScope;
import com.mushroom.expense.entity.User;
import com.mushroom.expense.repository.ApiTokenRepository;
import com.mushroom.expense.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
@Transactional
public class ApiTokenService {

    private static final Logger log = LoggerFactory.getLogger(ApiTokenService.class);

    public static final String TOKEN_PREFIX_MARKER = "mo_";
    private static final int RANDOM_BYTES_LENGTH = 32;
    private static final int DISPLAY_PREFIX_LENGTH = 11;
    private static final int MAX_NAME_LENGTH = 100;

    public static final Set<String> ELIGIBLE_ROLES = Set.of(
            "ROLE_MANAGER",
            "ROLE_ACCOUNTANT",
            "ROLE_SUPERVISOR",
            "ROLE_ADMIN"
    );

    public record CreatedToken(ApiToken token, String rawSecret) {
    }

    private final ApiTokenRepository apiTokenRepository;
    private final UserRepository userRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    public ApiTokenService(ApiTokenRepository apiTokenRepository, UserRepository userRepository) {
        this.apiTokenRepository = apiTokenRepository;
        this.userRepository = userRepository;
    }

    public CreatedToken createToken(
            User actor,
            Long targetUserId,
            String name,
            Collection<ApiTokenScope> scopes,
            LocalDate expiresOn) {

        validateEligibleUser(actor, "Current user is not permitted to manage API tokens.");

        String trimmedName = name != null ? name.trim() : "";
        if (trimmedName.isEmpty()) {
            throw new IllegalArgumentException("Token label is required.");
        }
        if (trimmedName.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Token label must be at most " + MAX_NAME_LENGTH + " characters.");
        }
        if (scopes == null || scopes.isEmpty()) {
            throw new IllegalArgumentException("At least one permission scope must be selected.");
        }

        User boundUser;
        if (targetUserId == null || targetUserId.equals(actor.getId())) {
            boundUser = actor;
        } else if ("ROLE_ADMIN".equals(actor.getRole())) {
            boundUser = userRepository.findById(targetUserId)
                    .orElseThrow(() -> new IllegalArgumentException("Target user not found: " + targetUserId));
            validateEligibleUser(boundUser, "Target user is not eligible for API tokens.");
        } else {
            throw new AccessDeniedException("Only administrators can issue tokens for another user.");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = null;
        if (expiresOn != null) {
            expiresAt = expiresOn.atTime(23, 59, 59);
            if (!expiresAt.isAfter(now)) {
                throw new IllegalArgumentException("Expiration date must be today or in the future.");
            }
        }

        String rawSecret = generateRawSecret();
        String prefix = rawSecret.substring(0, Math.min(DISPLAY_PREFIX_LENGTH, rawSecret.length()));
        String hash = sha256Hex(rawSecret);

        ApiToken token = new ApiToken();
        token.setName(trimmedName);
        token.setTokenPrefix(prefix);
        token.setTokenHash(hash);
        token.setUser(boundUser);
        token.setCreatedBy(actor);
        token.setScopes(scopes);
        token.setCreatedAt(now);
        token.setExpiresAt(expiresAt);
        token.setRevoked(false);

        ApiToken saved = apiTokenRepository.save(token);
        log.info("API token created: id={} prefix={} boundUser={} createdBy={} scopes={} expiresAt={}",
                saved.getId(), saved.getTokenPrefix(), boundUser.getUsername(),
                actor.getUsername(), saved.getScopesRaw(), saved.getExpiresAt());

        return new CreatedToken(saved, rawSecret);
    }

    public Optional<ApiToken> authenticateAndTouch(String rawSecret) {
        if (rawSecret == null || rawSecret.isBlank() || !rawSecret.startsWith(TOKEN_PREFIX_MARKER)) {
            return Optional.empty();
        }

        String hash = sha256Hex(rawSecret.trim());
        Optional<ApiToken> tokenOpt = apiTokenRepository.findByTokenHash(hash);
        if (tokenOpt.isEmpty()) {
            return Optional.empty();
        }

        ApiToken token = tokenOpt.get();
        LocalDateTime now = LocalDateTime.now();
        User boundUser = token.getUser();

        if (token.isRevoked()) {
            log.warn("MCP auth denied (revoked): tokenId={} prefix={}", token.getId(), token.getTokenPrefix());
            return Optional.empty();
        }
        if (token.isExpired(now)) {
            log.warn("MCP auth denied (expired): tokenId={} prefix={}", token.getId(), token.getTokenPrefix());
            return Optional.empty();
        }
        if (boundUser == null || !boundUser.isEnabled() || !ELIGIBLE_ROLES.contains(boundUser.getRole())) {
            log.warn("MCP auth denied (ineligible user): tokenId={} prefix={}", token.getId(), token.getTokenPrefix());
            return Optional.empty();
        }

        token.setLastUsedAt(now);
        apiTokenRepository.save(token);
        return Optional.of(token);
    }

    public ApiToken revokeToken(Long tokenId, User actor) {
        validateEligibleUser(actor, "Current user is not permitted to revoke API tokens.");

        ApiToken token = apiTokenRepository.findById(tokenId)
                .orElseThrow(() -> new IllegalArgumentException("API token not found: " + tokenId));

        boolean isAdmin = "ROLE_ADMIN".equals(actor.getRole());
        boolean isOwner = token.getUser() != null && token.getUser().getId().equals(actor.getId());
        if (!isAdmin && !isOwner) {
            log.warn("Unauthorized token revoke attempt: tokenId={} actor={} owner={}",
                    tokenId, actor.getUsername(),
                    token.getUser() != null ? token.getUser().getUsername() : "unknown");
            throw new AccessDeniedException("You are not authorized to revoke this API token.");
        }

        if (!token.isRevoked()) {
            token.setRevoked(true);
            token.setRevokedAt(LocalDateTime.now());
            token = apiTokenRepository.save(token);
            log.info("API token revoked: id={} prefix={} boundUser={} revokedBy={}",
                    token.getId(), token.getTokenPrefix(),
                    token.getUser() != null ? token.getUser().getUsername() : "unknown",
                    actor.getUsername());
        }
        return token;
    }

    @Transactional(readOnly = true)
    public List<ApiToken> findTokensForUser(User user) {
        return apiTokenRepository.findByUserOrderByCreatedAtDesc(user);
    }

    @Transactional(readOnly = true)
    public List<ApiToken> findAllTokens() {
        return apiTokenRepository.findAllByOrderByCreatedAtDesc();
    }

    private void validateEligibleUser(User user, String errorMessage) {
        if (user == null || !user.isEnabled() || !ELIGIBLE_ROLES.contains(user.getRole())) {
            throw new AccessDeniedException(errorMessage);
        }
    }

    private String generateRawSecret() {
        byte[] bytes = new byte[RANDOM_BYTES_LENGTH];
        secureRandom.nextBytes(bytes);
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return TOKEN_PREFIX_MARKER + encoded;
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
