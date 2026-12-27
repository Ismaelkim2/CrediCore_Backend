
package com.example.Credit.management.SecConfig;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import org.springframework.http.HttpMethod;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

@Configuration
public class SecurityConfig {

    // PasswordEncoder is intentionally defined only in AppConfig.java.

    @Bean
    public SecurityFilterChain filterChain(
            HttpSecurity http,
            JwtAuthenticationFilter jwtFilter
    ) throws Exception {

        http
                // CORS
                .cors(cors ->
                        cors.configurationSource(corsConfigurationSource())
                )

                // JWT-based authentication does not use CSRF sessions.
                .csrf(csrf -> csrf.disable())

                // Stateless authentication
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )

                // Authorization rules
                .authorizeHttpRequests(auth -> auth

                        // Allow browser preflight requests.
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        // PUBLIC AUTHENTICATION
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/auth/login",
                                "/api/auth/register",
                                "/api/auth/send-otp",
                                "/api/auth/verify-otp",
                                "/api/auth/verify-national-id",
                                "/api/auth/forgot-password",
                                "/api/auth/verify-account",
                                "/api/auth/invitations/validate",
                                "/api/auth/invitations/complete"
                        ).permitAll()

                        // Public authentication GET endpoints, if used.
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/auth/invitations/validate",
                                "/api/auth/verify-account"
                        ).permitAll()

                        // Public WebSocket and uploaded resources
                        .requestMatchers(
                                "/ws/**",
                                "/uploads/**",
                                "/api/accounts/image/**"
                        ).permitAll()

                        // PUBLIC TENANT SELF-ONBOARDING
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/tenant/onboarding/invitations/validate"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/tenant/onboarding/register"
                        ).permitAll()

                        // ADMIN ONLY
                        .requestMatchers(
                                "/api/auth/users/**",
                                "/api/auth/approve/**",
                                "/api/auth/reactivate/**",
                                "/api/auth/revert/**",
                                "/api/auth/delete/**",
                                "/api/auth/admin/**"
                        ).hasRole("ADMIN")

                        // STAFF CREATION
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/loans/staff"
                        ).hasRole("ADMIN")

                        // STAFF DIRECTORY
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/loans/staff"
                        ).hasAnyRole("ADMIN", "DATA_MANAGER")

                        // SIGNED-IN PASSWORD CHANGE
                        // Intentionally NOT public.
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/auth/change-password"
                        ).authenticated()

                        // ALL OTHER TENANT MANAGEMENT ENDPOINTS
                        .requestMatchers("/api/tenant/**")
                        .hasAnyRole("TENANT_AGENT", "ADMIN")

                        // ALL OTHER ENDPOINTS
                        .anyRequest().authenticated()
                )

                // JWT authentication filter
                .addFilterBefore(
                        jwtFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {

        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOrigins(List.of(
                "http://localhost:4200",

                // Previous deployment
                "https://credit-management1.netlify.app",

                // Current frontend deployment
                "https://creditbank-frontend.onrender.com",

                // CrediCore production domains
                "https://credicore.co.ke",
                "https://www.credicore.co.ke"
        ));

        config.setAllowedMethods(List.of(
                "GET",
                "POST",
                "PUT",
                "PATCH",
                "DELETE",
                "OPTIONS"
        ));

        config.setAllowedHeaders(List.of("*"));

        config.setExposedHeaders(List.of(
                "Authorization"
        ));

        config.setAllowCredentials(true);

        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", config);

        return source;
    }

    @Bean
    public ApplicationRunner runner(Environment env) {

        return args -> {
            System.out.println("======================================");
            System.out.println("CREDICORE SECURITY CONFIGURATION");
            System.out.println("SERVER PORT = " + env.getProperty("server.port"));
            System.out.println("JWT AUTHENTICATION = STATELESS");
            System.out.println("PUBLIC PASSWORD VERIFICATION = ENABLED");
            System.out.println("PUBLIC PASSWORD RESET = ENABLED");
            System.out.println("SIGNED-IN PASSWORD CHANGE = PROTECTED");
            System.out.println("======================================");
        };
    }

    @Configuration
    public static class WebConfig implements WebMvcConfigurer {

        @Value("${app.upload.property-images-dir:uploads/properties}")
        private String propertyImagesDirectory;

        @Override
        public void addResourceHandlers(
                ResourceHandlerRegistry registry
        ) {

            Path propertyImagesPath = Paths
                    .get(propertyImagesDirectory)
                    .toAbsolutePath()
                    .normalize();

            String resourceLocation =
                    propertyImagesPath.toUri().toString();

            registry
                    .addResourceHandler("/uploads/properties/**")
                    .addResourceLocations(resourceLocation);
        }
    }
}
