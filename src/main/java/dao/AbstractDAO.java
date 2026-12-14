package dao;

import config.ConnectionFactory;
import domain.Entity;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Template for JDBC DAOs: PreparedStatement only, try-with-resources everywhere, SQLException
 * wrapped in {@link DaoException}. Subclasses provide the table, the row mapper and the
 * insert/update statements. Methods that take a {@link Connection} join an outer transaction.
 */
public abstract class AbstractDAO<T extends Entity> implements GenericDAO<T, Long> {

    protected abstract String table();

    protected abstract String idColumn();

    protected abstract T map(ResultSet rs) throws SQLException;

    protected abstract T insert(Connection conn, T entity) throws SQLException;

    protected abstract boolean update(Connection conn, T entity) throws SQLException;

    protected String defaultOrder() {
        return idColumn();
    }

    @Override
    public Optional<T> findById(Long id) {
        return queryOne("SELECT * FROM " + table() + " WHERE " + idColumn() + " = ?", id);
    }

    @Override
    public List<T> findAll() {
        return query("SELECT * FROM " + table() + " ORDER BY " + defaultOrder());
    }

    @Override
    public T insert(T entity) {
        try (Connection conn = ConnectionFactory.getConnection()) {
            return insert(conn, entity);
        } catch (SQLException e) {
            throw new DaoException("Could not insert into " + table(), e);
        }
    }

    @Override
    public boolean update(T entity) {
        try (Connection conn = ConnectionFactory.getConnection()) {
            return update(conn, entity);
        } catch (SQLException e) {
            throw new DaoException("Could not update " + table(), e);
        }
    }

    @Override
    public boolean delete(Long id) {
        return execute("DELETE FROM " + table() + " WHERE " + idColumn() + " = ?", id) > 0;
    }

    protected List<T> query(String sql, Object... params) {
        try (Connection conn = ConnectionFactory.getConnection()) {
            return query(conn, sql, params);
        } catch (SQLException e) {
            throw new DaoException("Query failed on " + table(), e);
        }
    }

    protected List<T> query(Connection conn, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                List<T> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(map(rs));
                }
                return out;
            }
        }
    }

    protected Optional<T> queryOne(String sql, Object... params) {
        List<T> rows = query(sql, params);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    protected int execute(String sql, Object... params) {
        try (Connection conn = ConnectionFactory.getConnection()) {
            return execute(conn, sql, params);
        } catch (SQLException e) {
            throw new DaoException("Statement failed on " + table(), e);
        }
    }

    protected static int execute(Connection conn, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        }
    }

    protected static long insertKey(Connection conn, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, params);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0L;
            }
        }
    }

    protected static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p == null) {
                ps.setNull(i + 1, Types.NULL);
            } else if (p instanceof LocalDateTime t) {
                ps.setTimestamp(i + 1, Timestamp.valueOf(t));
            } else if (p instanceof LocalDate d) {
                ps.setDate(i + 1, java.sql.Date.valueOf(d));
            } else if (p instanceof Boolean b) {
                ps.setInt(i + 1, b ? 1 : 0);
            } else if (p instanceof Enum<?> en) {
                ps.setString(i + 1, en.name().toLowerCase());
            } else {
                ps.setObject(i + 1, p);
            }
        }
    }

    protected static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    protected static BigDecimal money(ResultSet rs, String column) throws SQLException {
        BigDecimal v = rs.getBigDecimal(column);
        return v == null ? BigDecimal.ZERO : v;
    }

    protected static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toLocalDateTime();
    }

    protected static LocalDate date(ResultSet rs, String column) throws SQLException {
        java.sql.Date d = rs.getDate(column);
        return d == null ? null : d.toLocalDate();
    }
}
