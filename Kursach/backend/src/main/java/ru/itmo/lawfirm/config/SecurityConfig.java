package ru.itmo.lawfirm.config;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import ru.itmo.lawfirm.service.AccountService;
import ru.itmo.lawfirm.service.LicenseService;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;

@Configuration
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, LicenseService licenses, @Value("${lawfirm.license-required}") boolean licenseRequired) throws Exception {
        if (licenseRequired) http.addFilterAfter(new LicenseGate(licenses), BasicAuthenticationFilter.class);
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").hasAnyRole("ADMIN", "MANAGER").anyRequest().denyAll())
                .httpBasic(b -> {
                }).build();
    }

    @Bean
    ApplicationRunner seedPasswordUpgrade(AccountService accounts) {
        return args -> accounts.upgradeDemoPasswords();
    }
}
