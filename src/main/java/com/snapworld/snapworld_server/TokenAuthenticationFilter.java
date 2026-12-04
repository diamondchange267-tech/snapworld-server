
package com.snapworld.snapworld_server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public class TokenAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger logger =
            LoggerFactory.getLogger(TokenAuthenticationFilter.class);

    private final JdbcTemplate jdbcTemplate;

    public TokenAuthenticationFilter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {

        String authorization = request.getHeader("Authorization");

        if (authorization != null && authorization.startsWith("Bearer ")) {

            String token = authorization.substring(7).trim();

            if (!token.isEmpty()) {
                try {
                    String tokenHash = sha256(token);

                    List<String> usernames = jdbcTemplate.query(
                            """
                            SELECT u.username
                            FROM user_sessions s
                            JOIN users u ON u.id = s.user_id
                            WHERE s.token_hash = ?
                            AND s.expires_at > CURRENT_TIMESTAMP
                            """,
                            (rs, rowNum) -> rs.getString("username"),
                            tokenHash
                    );

                    if (!usernames.isEmpty()
                            && SecurityContextHolder.getContext()
                            .getAuthentication() == null) {

                        String username = usernames.get(0);

                        var authentication =
                                new UsernamePasswordAuthenticationToken(
                                        username,
                                        null,
                                        List.of()
                                );

                        authentication.setDetails(
                                new WebAuthenticationDetailsSource()
                                        .buildDetails(request)
                        );

                        SecurityContextHolder.getContext()
                                .setAuthentication(authentication);

                        logger.info("Session authenticated for user: {}", username);

                    } else if (usernames.isEmpty()) {
                        logger.warn(
                                "No valid session found for {} {}",
                                request.getMethod(),
                                request.getRequestURI()
                        );
                    }

                } catch (Exception ex) {
                    logger.error(
                            "Token authentication database/check failed for {} {}",
                            request.getMethod(),
                            request.getRequestURI(),
                            ex
                    );

                    SecurityContextHolder.clearContext();
                }
            }
        } else {
            logger.warn(
                    "Authorization Bearer header missing for {} {}",
                    request.getMethod(),
                    request.getRequestURI()
            );
        }

        chain.doFilter(request, response);
    }

    private String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hash);

        } catch (Exception ex) {
            throw new IllegalStateException(
                    "Could not verify session token.", ex
            );
        }
    }
}
