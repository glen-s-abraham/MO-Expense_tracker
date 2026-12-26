package com.mushroom.expense.service;

import com.mushroom.expense.entity.ApiToken;
import com.mushroom.expense.entity.ApiTokenScope;
import com.mushroom.expense.entity.User;
import com.mushroom.expense.repository.ApiTokenRepository;
import com.mushroom.expense.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ApiTokenServiceTest {

    @Mock
    private ApiTokenRepository apiTokenRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private ApiTokenService apiTokenService;

    private User managerUser;
    private User accountantUser;
    private User adminUser;

    @BeforeEach
    void setUp() {
        managerUser = new User("manager", "pw", "ROLE_MANAGER");
        managerUser.setId(1L);
        managerUser.setEnabled(true);

        accountantUser = new User("glen-man", "pw", "ROLE_ACCOUNTANT");
        accountantUser.setId(2L);
        accountantUser.setEnabled(true);

        adminUser = new User("admin", "pw", "ROLE_ADMIN");
        adminUser.setId(3L);
        adminUser.setEnabled(true);
    }

    @Test
    void createToken_storesSha256HashAndReturnsRawSecretOnce() {
        when(apiTokenRepository.save(any(ApiToken.class))).thenAnswer(inv -> {
            ApiToken t = inv.getArgument(0);
            t.setId(10L);
            return t;
        });

        ApiTokenService.CreatedToken created = apiTokenService.createToken(
                accountantUser,
                null,
                "Telegram Bot",
                Set.of(ApiTokenScope.READ, ApiTokenScope.EXPENSE_WRITE),
                LocalDate.now().plusDays(30));

        assertNotNull(created.rawSecret());
        assertTrue(created.rawSecret().startsWith("mo_"));
        assertEquals(created.rawSecret().substring(0, 11), created.token().getTokenPrefix());
        assertEquals(ApiTokenService.sha256Hex(created.rawSecret()), created.token().getTokenHash());
        assertNotEquals(created.rawSecret(), created.token().getTokenHash());
        assertEquals(accountantUser, created.token().getUser());
        assertEquals(accountantUser, created.token().getCreatedBy());
        assertTrue(created.token().hasScope(ApiTokenScope.READ));
        assertTrue(created.token().hasScope(ApiTokenScope.EXPENSE_WRITE));
        assertFalse(created.token().hasScope(ApiTokenScope.INCOME_WRITE));
    }

    @Test
    void createToken_nonAdminCannotIssueForAnotherUser() {
        assertThrows(AccessDeniedException.class, () -> apiTokenService.createToken(
                managerUser,
                accountantUser.getId(),
                "Sneaky Token",
                List.of(ApiTokenScope.READ),
                null));
        verify(apiTokenRepository, never()).save(any());
    }

    @Test
    void createToken_adminCanIssueForAnotherEligibleUser() {
        when(userRepository.findById(accountantUser.getId())).thenReturn(Optional.of(accountantUser));
        when(apiTokenRepository.save(any(ApiToken.class))).thenAnswer(inv -> inv.getArgument(0));

        ApiTokenService.CreatedToken created = apiTokenService.createToken(
                adminUser,
                accountantUser.getId(),
                "Issued by Admin",
                List.of(ApiTokenScope.READ),
                null);

        assertEquals(accountantUser, created.token().getUser());
        assertEquals(adminUser, created.token().getCreatedBy());
    }

    @Test
    void createToken_rejectsBlankNameEmptyScopesOrPastExpiry() {
        assertThrows(IllegalArgumentException.class, () ->
                apiTokenService.createToken(managerUser, null, "   ", List.of(ApiTokenScope.READ), null));
        assertThrows(IllegalArgumentException.class, () ->
                apiTokenService.createToken(managerUser, null, "Bot", List.of(), null));
        assertThrows(IllegalArgumentException.class, () ->
                apiTokenService.createToken(managerUser, null, "Bot", List.of(ApiTokenScope.READ), LocalDate.now().minusDays(1)));
    }

    @Test
    void authenticateAndTouch_acceptsActiveAndRejectsRevokedExpiredOrDisabled() {
        String raw = "mo_testSecretValue1234567890";
        String hash = ApiTokenService.sha256Hex(raw);

        ApiToken active = new ApiToken();
        active.setId(1L);
        active.setTokenPrefix("mo_testSecr");
        active.setTokenHash(hash);
        active.setUser(accountantUser);
        active.setScopes(List.of(ApiTokenScope.READ));
        active.setRevoked(false);

        when(apiTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(active));
        when(apiTokenRepository.save(any(ApiToken.class))).thenAnswer(inv -> inv.getArgument(0));

        Optional<ApiToken> result = apiTokenService.authenticateAndTouch(raw);
        assertTrue(result.isPresent());
        assertNotNull(active.getLastUsedAt());

        // Revoked -> rejected
        active.setRevoked(true);
        assertTrue(apiTokenService.authenticateAndTouch(raw).isEmpty());

        // Expired -> rejected
        active.setRevoked(false);
        active.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        assertTrue(apiTokenService.authenticateAndTouch(raw).isEmpty());

        // Disabled user -> rejected
        active.setExpiresAt(null);
        accountantUser.setEnabled(false);
        assertTrue(apiTokenService.authenticateAndTouch(raw).isEmpty());

        // Invalid prefix -> never queries DB
        assertTrue(apiTokenService.authenticateAndTouch("bad_token").isEmpty());
    }

    @Test
    void revokeToken_ownerAndAdminAllowed_otherNonAdminDenied() {
        ApiToken token = new ApiToken();
        token.setId(55L);
        token.setName("Glen Bot");
        token.setTokenPrefix("mo_12345678");
        token.setUser(accountantUser);
        token.setRevoked(false);

        when(apiTokenRepository.findById(55L)).thenReturn(Optional.of(token));
        when(apiTokenRepository.save(any(ApiToken.class))).thenAnswer(inv -> inv.getArgument(0));

        // Another non-admin denied
        assertThrows(AccessDeniedException.class, () -> apiTokenService.revokeToken(55L, managerUser));
        assertFalse(token.isRevoked());

        // Owner allowed
        ApiToken revoked = apiTokenService.revokeToken(55L, accountantUser);
        assertTrue(revoked.isRevoked());
        assertNotNull(revoked.getRevokedAt());

        // Admin also allowed on an active token
        token.setRevoked(false);
        ApiToken revokedByAdmin = apiTokenService.revokeToken(55L, adminUser);
        assertTrue(revokedByAdmin.isRevoked());
    }
}
