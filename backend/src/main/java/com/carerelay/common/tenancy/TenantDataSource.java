package com.carerelay.common.tenancy;

import com.carerelay.common.security.Actor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Decorator around the connection pool (ADR 0010, multi-tenancy by row-level security). A connection borrowed while a
 * clinic user is signed in is told which clinic it works for; PostgreSQL then hides every other clinic's rows, even
 * from a query whose author forgot the {@code clinic_id} filter. The setting is removed before the connection goes
 * back to the pool, so it can never leak into the next request.
 */
public class TenantDataSource extends DelegatingDataSource {
    private static final Logger log = LoggerFactory.getLogger(TenantDataSource.class);
    static final String ROLE = "carerelay_tenant";

    private volatile Boolean roleAvailable;

    public TenantDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection c = super.getConnection();
        UUID clinic = currentClinic();
        if (clinic == null) return c;
        try {
            enter(c, clinic);
        } catch (SQLException e) {
            c.close();
            throw e;
        }
        return resetOnClose(c);
    }

    private static UUID currentClinic() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? a.clinicId() : null;
    }

    private void enter(Connection c, UUID clinic) throws SQLException {
        String sql = canUseRole(c)
                ? "SELECT set_config('app.clinic_id', ?, false), set_config('role', '" + ROLE + "', false)"
                : "SELECT set_config('app.clinic_id', ?, false)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, clinic.toString());
            ps.execute();
        }
    }

    private boolean canUseRole(Connection c) throws SQLException {
        Boolean known = roleAvailable;
        if (known != null) return known;
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '" + ROLE + "' AND pg_has_role(oid, 'MEMBER'))")) {
            rs.next();
            boolean found = rs.getBoolean(1);
            if (!found) log.info("Role {} is not available; clinic isolation relies on forced row security", ROLE);
            roleAvailable = found;
            return found;
        }
    }

    private static Connection resetOnClose(Connection c) {
        return (Connection) Proxy.newProxyInstance(TenantDataSource.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if ("close".equals(method.getName()) && !c.isClosed()) leave(c);
                    try {
                        return method.invoke(c, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /** If the setting cannot be removed, the connection is destroyed instead of reused. */
    private static void leave(Connection c) throws SQLException {
        try {
            if (!c.getAutoCommit()) {
                c.rollback();
                c.setAutoCommit(true);
            }
            try (Statement s = c.createStatement()) {
                s.execute("RESET ROLE; SELECT set_config('app.clinic_id', '', false)");
            }
        } catch (SQLException e) {
            c.abort(Runnable::run);
            log.warn("Dropped a pooled connection whose clinic setting could not be removed: {}", e.getMessage());
        }
    }
}
