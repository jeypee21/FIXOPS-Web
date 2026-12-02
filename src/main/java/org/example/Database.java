
package org.example;

import java.sql.*;
import java.util.*;

public class Database {

    private static final String URL =
            System.getenv().getOrDefault(
                    "DB_URL",
                    "jdbc:mysql://localhost:3306/computer_repair_shop"
            );

    private static final String USER =
            System.getenv().getOrDefault("DB_USER", "root");

    private static final String PASS =
            System.getenv().getOrDefault("DB_PASSWORD", "");

    public static Connection get() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASS);
    }

    // SELECT
    public static List<Map<String, Object>> query(
            String sql, Object... params
    ) throws SQLException {

        try (Connection c = get();
             PreparedStatement ps = c.prepareStatement(sql)) {

            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }

            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> rows = new ArrayList<>();

                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();

                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        Object v = rs.getObject(i);

                        if (v instanceof java.util.Date) {
                            v = v.toString();
                        }

                        row.put(md.getColumnLabel(i), v);
                    }

                    rows.add(row);
                }

                return rows;
            }
        }
    }

    // INSERT / UPDATE / DELETE
    public static int update(
            String sql, Object... params
    ) throws SQLException {

        try (Connection c = get();
             PreparedStatement ps = c.prepareStatement(sql)) {

            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }

            return ps.executeUpdate();
        }
    }
}
