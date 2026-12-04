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
}
