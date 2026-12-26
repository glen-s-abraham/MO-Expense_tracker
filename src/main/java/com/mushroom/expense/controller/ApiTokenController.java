package com.mushroom.expense.controller;

import com.mushroom.expense.entity.ApiTokenScope;
import com.mushroom.expense.entity.User;
import com.mushroom.expense.service.ApiTokenService;
import com.mushroom.expense.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping("/tokens")
@PreAuthorize("hasAnyRole('MANAGER', 'ACCOUNTANT', 'SUPERVISOR', 'ADMIN')")
public class ApiTokenController {

    private final ApiTokenService apiTokenService;
    private final UserService userService;

    public ApiTokenController(ApiTokenService apiTokenService, UserService userService) {
        this.apiTokenService = apiTokenService;
        this.userService = userService;
    }

    @GetMapping
    public String listTokens(
            @AuthenticationPrincipal UserDetails userDetails,
            HttpServletRequest request,
            Model model) {
        User currentUser = userService.findByUsername(userDetails.getUsername()).orElseThrow();
        boolean isAdmin = "ROLE_ADMIN".equals(currentUser.getRole());

        model.addAttribute("currentUser", currentUser);
        model.addAttribute("isAdmin", isAdmin);
        model.addAttribute("allScopes", ApiTokenScope.values());
        model.addAttribute("myTokens", apiTokenService.findTokensForUser(currentUser));
        model.addAttribute("mcpEndpointUrl", buildMcpEndpointUrl(request));

        if (isAdmin) {
            model.addAttribute("allTokens", apiTokenService.findAllTokens());
            model.addAttribute("eligibleUsers", userService.findAllUsers().stream()
                    .filter(u -> u.isEnabled() && ApiTokenService.ELIGIBLE_ROLES.contains(u.getRole()))
                    .toList());
        }

        return "tokens/index";
    }

    @PostMapping
    public String createToken(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam("name") String name,
            @RequestParam(value = "scopes", required = false) List<ApiTokenScope> scopes,
            @RequestParam(value = "expiresOn", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiresOn,
            @RequestParam(value = "targetUserId", required = false) Long targetUserId,
            RedirectAttributes redirectAttributes) {
        User currentUser = userService.findByUsername(userDetails.getUsername()).orElseThrow();

        try {
            ApiTokenService.CreatedToken created = apiTokenService.createToken(
                    currentUser, targetUserId, name, scopes, expiresOn);
            redirectAttributes.addFlashAttribute("createdTokenSecret", created.rawSecret());
            redirectAttributes.addFlashAttribute("createdTokenName", created.token().getName());
            redirectAttributes.addFlashAttribute("createdTokenPrefix", created.token().getTokenPrefix());
            redirectAttributes.addFlashAttribute("createdTokenOwner", created.token().getUser().getUsername());
        } catch (IllegalArgumentException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/tokens";
    }

    @PostMapping("/{id}/revoke")
    public String revokeToken(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails,
            RedirectAttributes redirectAttributes) {
        User currentUser = userService.findByUsername(userDetails.getUsername()).orElseThrow();

        try {
            var revoked = apiTokenService.revokeToken(id, currentUser);
            redirectAttributes.addFlashAttribute("successMessage",
                    "Token '" + revoked.getName() + "' (" + revoked.getTokenPrefix() + "...) has been revoked immediately.");
        } catch (IllegalArgumentException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/tokens";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseBody
    public ResponseEntity<String> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ex.getMessage());
    }

    private String buildMcpEndpointUrl(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        boolean standardPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return scheme + "://" + host + (standardPort ? "" : ":" + port) + request.getContextPath() + "/mcp";
    }
}
