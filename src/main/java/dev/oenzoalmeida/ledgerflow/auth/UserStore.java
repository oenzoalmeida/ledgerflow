package dev.oenzoalmeida.ledgerflow.auth;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

public class UserStore implements UserDetailsService {
    public record OrgRole(long orgId, String orgName, Role role) {}
    public record Member(long userId, String email, String name, Role role) {}

    private final JdbcClient jdbc;
    public UserStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override public UserDetails loadUserByUsername(String email) {
        return find(email).orElseThrow(() -> new UsernameNotFoundException("usuario nao encontrado"));
    }

    public Optional<AppUser> find(String email) {
        return jdbc.sql("SELECT id, email, name, password_hash, active, platform_admin FROM app_users WHERE lower(email)=lower(:e)")
                .param("e", email == null ? "" : email.trim())
                .query((rs, n) -> new AppUser(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5), rs.getBoolean(6)))
                .optional();
    }

    public long create(String email, String name, String hash, boolean platformAdmin) {
        return jdbc.sql("INSERT INTO app_users(email, name, password_hash, platform_admin) VALUES (:e,:n,:h,:p) RETURNING id")
                .param("e", email.trim()).param("n", name.trim()).param("h", hash).param("p", platformAdmin)
                .query(Long.class).single();
    }

    public Optional<Role> roleIn(long userId, long orgId) {
        return jdbc.sql("SELECT role FROM memberships WHERE user_id=:u AND organization_id=:o").param("u", userId).param("o", orgId)
                .query(String.class).optional().map(Role::valueOf);
    }

    public List<OrgRole> orgsOf(long userId) {
        return jdbc.sql("SELECT o.id, o.name, m.role FROM memberships m JOIN organizations o ON o.id=m.organization_id WHERE m.user_id=:u ORDER BY o.name")
                .param("u", userId).query((rs, n) -> new OrgRole(rs.getLong(1), rs.getString(2), Role.valueOf(rs.getString(3)))).list();
    }

    public List<Member> members(long orgId) {
        return jdbc.sql("SELECT u.id, u.email, u.name, m.role FROM memberships m JOIN app_users u ON u.id=m.user_id WHERE m.organization_id=:o ORDER BY u.name")
                .param("o", orgId).query((rs, n) -> new Member(rs.getLong(1), rs.getString(2), rs.getString(3), Role.valueOf(rs.getString(4)))).list();
    }

    public void setMembership(long userId, long orgId, Role role) {
        jdbc.sql("INSERT INTO memberships(user_id, organization_id, role) VALUES (:u,:o,:r) ON CONFLICT (user_id, organization_id) DO UPDATE SET role=EXCLUDED.role")
                .param("u", userId).param("o", orgId).param("r", role.name()).update();
    }

    public long countAdmins(long orgId) {
        return jdbc.sql("SELECT count(*) FROM memberships WHERE organization_id=:o AND role='ORG_ADMIN'").param("o", orgId).query(Long.class).single();
    }

    public boolean removeMembership(long userId, long orgId) {
        return jdbc.sql("DELETE FROM memberships WHERE user_id=:u AND organization_id=:o").param("u", userId).param("o", orgId).update() == 1;
    }

    public java.util.Optional<Role> memberRole(long userId, long orgId) { return roleIn(userId, orgId); }

    public Optional<AppUser> findById(long id) {
        return jdbc.sql("SELECT id, email, name, password_hash, active, platform_admin FROM app_users WHERE id=:i").param("i", id)
                .query((rs, n) -> new AppUser(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5), rs.getBoolean(6))).optional();
    }
    public void updatePassword(long userId, String hash) {
        jdbc.sql("UPDATE app_users SET password_hash=:h, password_changed_at=now() WHERE id=:i").param("h", hash).param("i", userId).update();
        jdbc.sql("UPDATE password_resets SET used_at=now() WHERE user_id=:i AND used_at IS NULL").param("i", userId).update();
    }
    public void updateName(long userId, String name) { jdbc.sql("UPDATE app_users SET name=:n WHERE id=:i").param("n", name.trim()).param("i", userId).update(); }
    public void updateProfile(long userId, String name, String email, boolean active) {
        jdbc.sql("UPDATE app_users SET name=:n, email=:e, active=:a WHERE id=:i").param("n", name.trim()).param("e", email.trim()).param("a", active).param("i", userId).update();
    }
    /** Guarda so o hash do token. Links anteriores ainda nao usados deixam de valer. */
    public void issueReset(long userId, long createdBy, String tokenHash, java.time.Duration ttl) {
        jdbc.sql("UPDATE password_resets SET used_at=now() WHERE user_id=:u AND used_at IS NULL").param("u", userId).update();
        jdbc.sql("INSERT INTO password_resets(user_id, token_hash, created_by, expires_at) VALUES (:u,:h,:c, now() + make_interval(secs => :s))")
                .param("u", userId).param("h", tokenHash).param("c", createdBy).param("s", (double) ttl.toSeconds()).update();
    }
    public Optional<Long> resetOwner(String tokenHash) {
        return jdbc.sql("SELECT user_id FROM password_resets WHERE token_hash=:h AND used_at IS NULL AND expires_at > now()").param("h", tokenHash).query(Long.class).optional();
    }
    /** Consome o token de forma atomica: so um uso valido. */
    public Optional<Long> consumeReset(String tokenHash) {
        return jdbc.sql("UPDATE password_resets SET used_at=now() WHERE token_hash=:h AND used_at IS NULL AND expires_at > now() RETURNING user_id").param("h", tokenHash).query(Long.class).optional();
    }
}
