
package com.snapworld.snapworld_server;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public TokenAuthenticationFilter tokenAuthenticationFilter(
            JdbcTemplate jdbcTemplate) {
        return new TokenAuthenticationFilter(jdbcTemplate);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            TokenAuthenticationFilter tokenFilter) throws Exception {

        http
            .csrf(csrf -> csrf.disable())

            .sessionManagement(session ->
                session.sessionCreationPolicy(
                    SessionCreationPolicy.STATELESS
                )
            )

            .authorizeHttpRequests(auth -> auth

                // Public health endpoints
                .requestMatchers(
                    "/",
                    "/api/status",
                    "/api/health"
                ).permitAll()

                // Public call page only
                .requestMatchers(
                    HttpMethod.GET,
                    "/call.html"
                ).permitAll()

                // Registration and login
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/auth/register",
                    "/api/auth/login"
                ).permitAll()

                // Public video streams
                .requestMatchers(
                    HttpMethod.GET,
                    "/api/videos/*/stream"
                ).permitAll()

                // All other API operations require authentication
                .anyRequest().authenticated()
            )

            .httpBasic(basic -> basic.disable())
            .formLogin(form -> form.disable());

        http.addFilterBefore(
            tokenFilter,
            UsernamePasswordAuthenticationFilter.class
        );

        return http.build();
    }
}
