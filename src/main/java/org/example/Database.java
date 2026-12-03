
package org.example;

import java.sql.*;
import java.util.*;

public class Database {

    private static String getEnv(String key, String fallback) {
        String value = System.getenv(key);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    private static final String URL = getEnv(
            "DB_URL",
            "jdbc:mysql://" +
                    getEnv("MYSQLHOST", "localhost") + ":" +
                    getEnv("MYSQLPORT", "3306") + "/" +
                    getEnv("MYSQLDATABASE", "computer_repair_shop") +
                    "?serverTimezone=UTC&sslMode=PREFERRED"
    );

    private static final String USER = getEnv(
            "DB_USER",
            getEnv("MYSQLUSER", "root")
    );

    private static final String PASS = getEnv(
            "DB_PASSWORD",
            getEnv("MYSQLPASSWORD", "")
    );
    public static Connection get() throws SQLException {
        System.out.println("MYSQL URL: " + URL);
        System.out.println("MYSQL USER: " + USER);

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
