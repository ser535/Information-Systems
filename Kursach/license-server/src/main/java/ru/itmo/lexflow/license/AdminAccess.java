package ru.itmo.lexflow.license;

import java.io.IOException;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class AdminAccess {
  static final String USER = "admin";

  // Bootstrapping and resetting the administrator is only possible on the host.
  static void password(Path directory, boolean generate) throws IOException {
    if (!Files.isDirectory(directory)) throw new IllegalStateException("Сначала выполните init");
    String password;
    if (generate) {
      byte[] secret = new byte[18];
      new SecureRandom().nextBytes(secret);
      password = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    } else {
      var console = System.console();
      if (console == null) throw new IllegalArgumentException("Для ввода пароля нужен терминал");
      char[] first = console.readPassword("Новый пароль администратора: ");
      char[] second = console.readPassword("Повторите пароль: ");
      if (first == null || !Arrays.equals(first, second))
        throw new IllegalArgumentException("Пароли не совпадают");
      password = new String(first);
      Arrays.fill(first, ' ');
      Arrays.fill(second, ' ');
    }
    if (password.isBlank()
        || password.length() < 12
        || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
      throw new IllegalArgumentException(
          "Пароль должен содержать не менее 12 символов и занимать до 72 байт");
    Path tmp = Files.createTempFile(directory, ".admin-", ".tmp");
    try {
      Files.writeString(tmp, new BCryptPasswordEncoder(12).encode(password));
      Files.move(
          tmp,
          directory.resolve("admin.bcrypt"),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(tmp);
    }
    if (generate) System.out.println(password);
    else
      System.out.println("Пароль сохранён. Перезапустите службу для завершения открытых сессий.");
  }

  @Bean
  PasswordEncoder encoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  UserDetailsService users(LicenseStore store) {
    return name -> {
      if (!USER.equals(name)) throw new UsernameNotFoundException("Неверные данные");
      try {
        String hash = Files.readString(store.adminFile()).strip();
        return User.withUsername(USER).password(hash).roles("SUPERADMIN").build();
      } catch (IOException e) {
        throw new UsernameNotFoundException("Веб-доступ не настроен");
      }
    };
  }

  @Bean
  SecurityFilterChain admin(HttpSecurity http) throws Exception {
    // The signed installation protocol remains independent of browser sessions.
    return http.securityMatcher("/api/admin/**")
        .authorizeHttpRequests(
            a ->
                a.requestMatchers("/api/admin/session", "/api/admin/login")
                    .permitAll()
                    .anyRequest()
                    .hasRole("SUPERADMIN"))
        .requestCache(c -> c.disable())
        .formLogin(
            f ->
                f.loginProcessingUrl("/api/admin/login")
                    .successHandler((req, res, auth) -> res.setStatus(204))
                    .failureHandler((req, res, e) -> res.setStatus(401)))
        .logout(
            l ->
                l.logoutUrl("/api/admin/logout")
                    .logoutSuccessHandler((req, res, auth) -> res.setStatus(204)))
        .exceptionHandling(
            e ->
                e.authenticationEntryPoint((req, res, ex) -> res.setStatus(401))
                    .accessDeniedHandler((req, res, ex) -> res.setStatus(403)))
        .build();
  }
}
