package station;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/** 在调用方持有的同一条连接上工作。这里不提交事务，也不拼接用户输入。 */
final class Sql {
    private Sql() {}

    @FunctionalInterface
    interface Mapper<T> { T read(ResultSet row) throws SQLException; }

    static <T> List<T> list(Connection c, String sql, Mapper<T> mapper, Object... args)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rows = ps.executeQuery()) {
                List<T> result = new ArrayList<>();
                while (rows.next()) result.add(mapper.read(rows));
                return result;
            }
        }
    }

    static <T> T first(Connection c, String sql, Mapper<T> mapper, Object... args)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rows = ps.executeQuery()) {
                return rows.next() ? mapper.read(rows) : null;
            }
        }
    }

    static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        }
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
    }
}
