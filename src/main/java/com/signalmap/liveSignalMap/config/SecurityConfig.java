
package com.signalmap.liveSignalMap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http, RequestLimitsProperties limits, ObjectMapper objectMapper
    ) throws Exception {

        http
                .csrf(AbstractHttpConfigurer::disable)

                .sessionManagement(session -> session
                        .sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/auditoriums/map-regions",
                                "/api/heatmap/wifi",
                                "/api/heatmap/mobile",
                                "/api/v2/heatmap/wifi",
                                "/api/v2/heatmap/mobile",
                                "/actuator/health"
                        ).permitAll()
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v2/measurements/wifi",
                                "/api/v2/measurements/mobile"
                        ).permitAll()

                        // The static map route must take precedence over the catalog ID.
                        .requestMatchers("/api/auditoriums/map-regions").denyAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/auditoriums",
                                "/api/auditoriums/{id}",
                                "/api/bssid",
                                "/api/bssid/{bssid}"
                        ).hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/auditoriums", "/api/bssid").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/auditoriums/{id}").hasRole("ADMIN")
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/auditoriums/{id}",
                                "/api/bssid/{id}"
                        ).hasRole("ADMIN")

                        .anyRequest().denyAll()
                )

                .addFilterAfter(new MeasurementBodyLimitFilter(limits, objectMapper), AuthorizationFilter.class)
                .httpBasic(basic -> {});

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }


    @Bean
    public UserDetailsService userDetailsService(
            @Value("${app.security.admin.username}") String username,
            @Value("${app.security.admin.password}") String passwordHash
    ) {
        if (username.isBlank()) {
            throw new IllegalStateException(
                    "Admin username must not be blank"
            );
        }

        if (!passwordHash.matches(
                "^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$"
        )) {
            throw new IllegalStateException(
                    "Admin password must be a valid BCrypt hash"
            );
        }

        UserDetails admin = User.builder()
                .username(username)
                .password(passwordHash)
                .roles("ADMIN")
                .build();

        return new InMemoryUserDetailsManager(admin);
    }


}
