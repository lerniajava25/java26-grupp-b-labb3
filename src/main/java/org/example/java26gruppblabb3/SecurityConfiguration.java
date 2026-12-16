package org.example.java26gruppblabb3;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

@Configuration
public class SecurityConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/", "/index.html", "/favicon.ico", "/api/session").permitAll()
                        .requestMatchers("/api/clearer/verification").hasRole("CLEARER")
                        .requestMatchers(HttpMethod.GET, "/api/admin/verification-applications").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/admin/verification-applications/*/approve").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/orders").hasAnyRole("USER", "CLEARER")
                        .requestMatchers(HttpMethod.GET, "/api/orders", "/api/orders/*",
                                "/api/orders/*/photos/*").hasAnyRole("USER", "CLEARER")
                        .requestMatchers(HttpMethod.PUT, "/api/orders/*").hasAnyRole("USER", "CLEARER")
                        .requestMatchers(HttpMethod.DELETE, "/api/orders/*").hasAnyRole("USER", "CLEARER")
                        .requestMatchers(HttpMethod.POST, "/api/orders/*/claim").hasRole("CLEARER")
                        .requestMatchers("/api/**").denyAll()
                        .anyRequest().denyAll())
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                                request -> request.getServletPath().equals("/api")
                                        || request.getServletPath().startsWith("/api/")))
                .formLogin(form -> form
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/?loginError"))
                .logout(logout -> logout.logoutSuccessUrl("/?logout"));
        return http.build();
    }
}
