package org.example.java26gruppblabb3;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/session")
public class SessionController {
    @GetMapping
    public SessionDetails getSession(Authentication authentication, CsrfToken csrfToken) {
        boolean authenticated = authentication != null
                && !(authentication instanceof AnonymousAuthenticationToken);
        String username = authenticated ? authentication.getName() : null;
        String role = authenticated
                ? authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring("ROLE_".length()))
                .findFirst()
                .orElse(null)
                : null;
        return new SessionDetails(authenticated, username, role, csrfToken.getToken(), csrfToken.getHeaderName(),
                csrfToken.getParameterName());
    }

    public record SessionDetails(
            boolean authenticated,
            String username,
            String role,
            String csrfToken,
            String csrfHeaderName,
            String csrfParameterName
    ) {
    }
}
