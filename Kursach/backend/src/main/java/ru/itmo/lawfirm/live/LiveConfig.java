package ru.itmo.lawfirm.live;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
@Profile("!legacy")
class LiveConfig implements WebMvcConfigurer {
  public void addViewControllers(ViewControllerRegistry r) {
    for (String path : new String[] {"/cases", "/cases/{id}", "/admin", "/persons"})
      r.addViewController(path).setViewName("forward:/index.html");
  }

  private void reject(jakarta.servlet.http.HttpServletResponse res, int code)
      throws java.io.IOException {
    res.setStatus(code);
    res.setContentType("application/json;charset=UTF-8");
    res.getWriter()
        .write("{\"message\":\"" + (code == 401 ? "Войдите в систему" : "Доступ запрещён") + "\"}");
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  SmartInitializingSingleton initialAdmin(
      Data db,
      Directory directory,
      Environment env,
      PlatformTransactionManager manager,
      ru.itmo.lawfirm.service.LicenseService licenses) {
    return () ->
        new TransactionTemplate(manager)
            .executeWithoutResult(
                status -> {
                  db.sql.queryForList("select pg_advisory_xact_lock(42389)");
                  boolean setup = env.getProperty("LEXFLOW_SETUP", Boolean.class, false);
                  if (Boolean.TRUE.equals(
                      db.sql.queryForObject("select exists(select from users)", Boolean.class))) {
                    if (setup)
                      throw new IllegalStateException(
                          "Установка уже выполнена. Используйте запуск.");
                    return;
                  }
                  if (setup || (licenses.status().required() && !licenses.localMode())) {
                    if (!licenses.status().required())
                      throw new IllegalStateException("Лицензирование не настроено");
                    licenses.activate(env.getProperty("LEXFLOW_SETUP_KEY", ""));
                  } else if (licenses.localMode()) {
                    throw new IllegalStateException("Сначала выполните ./lexflow install");
                  }
                  var login = env.getProperty("LEXFLOW_ADMIN_LOGIN", "");
                  var password = env.getProperty("LEXFLOW_ADMIN_PASSWORD", "");
                  if (login.isBlank() || password.isBlank())
                    throw new IllegalStateException(
                        "Для первого запуска задайте LEXFLOW_ADMIN_LOGIN и LEXFLOW_ADMIN_PASSWORD");
                  var admin =
                      Data.obj()
                          .put("login", login)
                          .put("password", password)
                          .put("name", "Администратор")
                          .put("admin", true);
                  int id = directory.staff(admin, -1);
                  db.one("select id from staff where id=? and admin and active", id);
                });
  }

  @Bean
  SecurityFilterChain web(HttpSecurity h, Data db) throws Exception {
    return h.csrf(
            c ->
                c.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                    .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
        .logout(l -> l.disable())
        .authorizeHttpRequests(
            a ->
                a.requestMatchers("/api/auth/login", "/api/auth/csrf", "/api/workspace")
                    .permitAll()
                    .requestMatchers("/api/**")
                    .access(
                        (auth, ctx) -> {
                          var req = ctx.getRequest();
                          var staff = db.current(req);
                          boolean allowed =
                              staff != null
                                  && (!req.getServletPath().startsWith("/api/admin/")
                                      || staff.path("admin").asBoolean());
                          if (req.getServletPath().equals("/api/events")) {
                            String expected = req.getScheme() + "://" + req.getHeader("Host");
                            allowed &= expected.equals(req.getHeader("Origin"));
                          }
                          return new AuthorizationDecision(allowed);
                        })
                    .anyRequest()
                    .permitAll())
        .exceptionHandling(
            e ->
                e.authenticationEntryPoint(
                        (req, res, x) -> reject(res, db.current(req) == null ? 401 : 403))
                    .accessDeniedHandler((req, res, x) -> reject(res, 403)))
        .build();
  }
}
