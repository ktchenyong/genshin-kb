package com.genshin.kb.infra.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;

import java.sql.Array;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/**
 * PostgreSQL 特有 JDBC 适配：向量字面量、原生 text[]/bigint[] 绑定、事务绑定连接管理。
 * 仅持久层实现可见，Service 不接触任何 PG 类型语法。
 */
final class PgSqlSupport {
    private PgSqlSupport() {
    }

    static String vectorLiteral(float[] vec) {
        StringBuilder sb = new StringBuilder(vec.length * 9 + 2);
        sb.append('[');
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(String.format(Locale.ROOT, "%.6f", vec[i]));
        }
        return sb.append(']').toString();
    }

    static Array textArray(Connection conn, List<String> values) throws SQLException {
        return conn.createArrayOf("text", values == null ? new String[0] : values.toArray(String[]::new));
    }

    static Array bigintArray(Connection conn, Long[] values) throws SQLException {
        return conn.createArrayOf("bigint", values == null ? new Long[0] : values);
    }

    static <T> T withConnection(JdbcTemplate jdbc, String errorContext, PgWork<T> work) {
        Connection conn = DataSourceUtils.getConnection(jdbc.getDataSource());
        try {
            return work.run(conn);
        } catch (SQLException e) {
            throw new IllegalStateException(errorContext, e);
        } finally {
            DataSourceUtils.releaseConnection(conn, jdbc.getDataSource());
        }
    }

    @FunctionalInterface
    interface PgWork<T> {
        T run(Connection conn) throws SQLException;
    }
}
