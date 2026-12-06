package com.example.baget.config;

import com.example.baget.jwt.JwtRequestFilter;
import com.example.baget.jwt.MyUserDetailsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@EnableWebSecurity
@Configuration
public class SecurityConfig {
    private final JwtRequestFilter jwtRequestFilter;
    private final MyUserDetailsService userDetailsService;

    public SecurityConfig(JwtRequestFilter jwtRequestFilter, MyUserDetailsService userDetailsService) {
        this.jwtRequestFilter = jwtRequestFilter;
        this.userDetailsService = userDetailsService;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, AuthenticationManager authenticationManager) throws Exception {
        return http
                .cors(cors -> cors.configurationSource(request -> {
                    CorsConfiguration config = new CorsConfiguration();
                    config.setAllowedOrigins(Collections.singletonList("*")); // або список конкретних доменів
                    config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
                    config.setAllowedHeaders(List.of("*"));
                    return config;
                }))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
//        Set permissions on endpoints
                .authorizeHttpRequests(auth -> auth
//            our public endpoints
                        .requestMatchers("/api/admin/branches", "/api/admin/branches/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/company-details", "/api/admin/company-details/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/paspartu-articles", "/api/admin/paspartu-articles/**").hasRole("ADMIN")
                        .requestMatchers("/api/users").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/users/{id}").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/authentication-docs/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/favicon.ico").permitAll()
                        .requestMatchers("/swagger-ui/**", "v3/api-docs/**").permitAll()
                        .requestMatchers("/auth/signup").hasRole("ADMIN") // ОБМЕЖЕННЯ ПЕРШИМ
                        .requestMatchers("/auth/login", "/auth/password-recovery", "/auth/reset-password").permitAll()
                        .requestMatchers("/api/qrcode/invoices/public/**").permitAll()
                        .requestMatchers("/api/chat").permitAll()
                        .requestMatchers("/scale/**").permitAll()
                        .anyRequest().access((authentication, context) -> {
                            var current = authentication.get();
                            if (current == null || !current.isAuthenticated() || current instanceof AnonymousAuthenticationToken) {
                                return new AuthorizationDecision(false);
                            }
                            var authorities = current.getAuthorities().stream()
                                    .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                                    .collect(java.util.stream.Collectors.toSet());
                            boolean courierOnly = authorities.contains("ROLE_COURIER")
                                    && !authorities.contains("ROLE_ADMIN");
                            if (!courierOnly) {
                                return new AuthorizationDecision(true);
                            }

                            // Couriers must not use other authenticated APIs even if they
                            // combine ROLE_COURIER with another non-admin role.
                            String path = context.getRequest().getServletPath();
                            boolean allowed = "/auth/check-role".equals(path)
                                    || "/api/branch/manager".equals(path)
                                    || "/api/warehouse/assortment".equals(path)
                                    || path.startsWith("/api/warehouse/assortment/");
                            return new AuthorizationDecision(allowed);
                        }))
                .authenticationManager(authenticationManager)

//        We need jwt filter before the UsernamePasswordAuthenticationFilter.
//        Since we need every request to be authenticated before going through Spring security filter.
//        (UsernamePasswordAuthenticationFilter creates a UsernamePasswordAuthenticationToken from a username and password that are submitted in the HttpServletRequest.)
                .addFilterBefore(jwtRequestFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
     }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(HttpSecurity http) throws Exception {
        AuthenticationManagerBuilder authenticationManagerBuilder = http.getSharedObject(AuthenticationManagerBuilder.class);
        authenticationManagerBuilder.userDetailsService(userDetailsService).passwordEncoder(passwordEncoder());
        return authenticationManagerBuilder.build();
    }
}
