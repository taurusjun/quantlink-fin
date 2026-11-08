package com.quantlink.fin.control.config;

import com.quantlink.fin.control.mapper.UserMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;
import java.util.Map;

@Configuration
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(Customizer.withDefaults())
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/health", "/actuator/health", "/ws/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/**").hasAnyRole("ADMIN", "TRADER", "RISK", "VIEWER")
                .requestMatchers(HttpMethod.PUT, "/api/v1/me/**").hasAnyRole("ADMIN", "TRADER", "RISK", "VIEWER")
                .requestMatchers(HttpMethod.POST, "/api/v1/emergency/**")
                    .hasAnyRole("ADMIN", "TRADER", "RISK")
                .requestMatchers(HttpMethod.POST, "/api/v1/**").hasAnyRole("ADMIN", "TRADER")
                .anyRequest().authenticated())
            .httpBasic(Customizer.withDefaults())
            // Do not send WWW-Authenticate: browsers would show their native
            // basic-auth dialog instead of letting the React login page handle 401.
            .exceptionHandling(ex -> ex.authenticationEntryPoint(
                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(UserMapper userMapper) {
        return username -> {
            Map<String, Object> user = userMapper.findActiveUser(username);
            if (user == null) {
                throw new UsernameNotFoundException("unknown user: " + username);
            }
            String role = String.valueOf(user.get("role"));
            String normalized = role.startsWith("ROLE_") ? role.substring(5) : role;
            return User.withUsername(String.valueOf(user.get("username")))
                .password(String.valueOf(user.get("password_hash")))
                .roles(normalized.toUpperCase())
                .build();
        };
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of(
            "http://127.0.0.1:5173", "http://localhost:5173",
            "http://127.0.0.1:3000", "http://localhost:3000",
            "https://101.43.54.190:8443"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
