package ru.itmo.lawfirm.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.userdetails.*;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.api.Requests.UserInput;
import ru.itmo.lawfirm.model.*;
import ru.itmo.lawfirm.repository.*;

@Service
public class AccountService implements UserDetailsService {
    private final UserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository links;
    private final PasswordEncoder encoder;
    private final EntityManager em;
    private final boolean demoPasswords;

    public AccountService(UserRepository users, RoleRepository roles, UserRoleRepository links, PasswordEncoder encoder,
                          EntityManager em, @Value("${lawfirm.demo-seed-passwords}") boolean demoPasswords) {
        this.users = users;
        this.roles = roles;
        this.links = links;
        this.encoder = encoder;
        this.em = em;
        this.demoPasswords = demoPasswords;
    }

    public record AccountView(ru.itmo.lawfirm.model.User user, List<String> roles) {
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        var u = users.findByEmail(username).orElseThrow(() -> new UsernameNotFoundException("Account not found"));
        var names = roleNames(u.id);
        String hash = new String(u.passwordHash, StandardCharsets.UTF_8);
        if (!hash.startsWith("$2")) hash = "{unusable}";
        return org.springframework.security.core.userdetails.User.withUsername(u.email).password(hash)
                .roles(names.toArray(String[]::new)).disabled(!u.isActive).build();
    }

    @Transactional(readOnly = true)
    public int actor(String email) {
        return users.findByEmail(email).orElseThrow(() -> ApiException.missing("Account not found")).id;
    }

    @Transactional(readOnly = true)
    public List<AccountView> list() {
        return users.findAll().stream().map(u -> new AccountView(u, roleNames(u.id))).toList();
    }

    @Transactional
    public AccountView create(UserInput in) {
        String email = in.email().trim().toLowerCase(Locale.ROOT);
        Role role = roles.findByCode(in.role().toUpperCase(Locale.ROOT)).orElseThrow(() -> ApiException.bad("Unknown role"));
        if (users.findByEmail(email).isPresent()) throw ApiException.conflict("Email already registered");
        var u = new ru.itmo.lawfirm.model.User();
        u.email = email;
        u.fullName = in.fullName();
        u.isActive = true;
        u.passwordHash = hash(in.password());
        users.saveAndFlush(u);
        var link = new UserRole();
        link.userId = u.id;
        link.roleId = role.id;
        em.persist(link);
        em.flush();
        em.refresh(u);
        return new AccountView(u, List.of(role.code));
    }

    @Transactional
    public AccountView setActive(int id, boolean active, int actor) {
        if (id == actor && !active) throw ApiException.bad("Cannot deactivate your own account");
        var u = users.findById(id).orElseThrow(() -> ApiException.missing("User not found"));
        u.isActive = active;
        em.flush();
        return new AccountView(u, roleNames(id));
    }

    @Transactional
    public AccountView assignRole(int id, String code) {
        var u = users.findById(id).orElseThrow(() -> ApiException.missing("User not found"));
        var role = roles.findByCode(code.toUpperCase(Locale.ROOT)).orElseThrow(() -> ApiException.bad("Unknown role"));
        if (!links.existsById(new UserRole.Key(id, role.id))) {
            var link = new UserRole();
            link.userId = id;
            link.roleId = role.id;
            em.persist(link);
        }
        em.flush();
        return new AccountView(u, roleNames(id));
    }

    @Transactional
    public void upgradeDemoPasswords() {
        if (!demoPasswords) return;
        Map<String, String> demo = Map.of("admin@lawfirm.ru", "admin123", "manager1@lawfirm.ru", "manager123", "manager2@lawfirm.ru", "manager123");
        for (var e : demo.entrySet())
            users.findByEmail(e.getKey()).ifPresent(u -> {
                try {
                    byte[] original = MessageDigest.getInstance("SHA-256").digest(e.getValue().getBytes(StandardCharsets.UTF_8));
                    if (MessageDigest.isEqual(original, u.passwordHash)) u.passwordHash = hash(e.getValue());
                } catch (java.security.NoSuchAlgorithmException ex) {
                    throw new IllegalStateException(ex);
                }
            });
    }

    private byte[] hash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw ApiException.bad("Password exceeds BCrypt's 72-byte limit");
        return encoder.encode(password).getBytes(StandardCharsets.UTF_8);
    }

    private List<String> roleNames(int id) {
        return roles.findAllById(links.findByUserId(id).stream().map(x -> x.roleId).toList()).stream().map(x -> x.code).toList();
    }
}
