package org.example;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import com.password4j.Password;
import io.javalin.Javalin;
import io.javalin.http.HttpResponseException;
import io.javalin.http.UnauthorizedResponse;
import io.javalin.http.staticfiles.Location;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.eclipse.jetty.server.session.SessionHandler;
import org.eclipse.jetty.http.HttpCookie;
import com.password4j.Argon2Function;
import java.util.Locale;

import java.math.BigDecimal;
import java.util.*;

public class App {

    private static final Map<String, Integer> loginAttempts = new ConcurrentHashMap<>();
    private static final Map<String, Long> blockedUntil = new ConcurrentHashMap<>();

    private static final int MAX_LOGIN_ATTEMPTS = 10;
    private static final long LOCKOUT_TIME = TimeUnit.MINUTES.toMillis(15);

    public static void main(String[] args) {
        SessionHandler sessionHandler = new SessionHandler();

        sessionHandler.setHttpOnly(true);
        sessionHandler.setSecureRequestOnly(true);
        sessionHandler.setSameSite(HttpCookie.SameSite.LAX);
        sessionHandler.setMaxInactiveInterval(30 * 60);

        Javalin app = Javalin.create(config -> {
            config.staticFiles.add("/public", Location.CLASSPATH);

            config.jetty.modifyServletContextHandler(handler ->
                    handler.setSessionHandler(sessionHandler)
            );

        }).start("0.0.0.0", 8080);
        // ---------- LOGIN ----------
        // Bawal pumasok sa kahit anong /api maliban kung naka-login
        app.before("/api/*", ctx -> {
            String p = ctx.path();
            if (p.equals("/api/login") || p.equals("/api/logout")) return;
            if (ctx.sessionAttribute("admin") == null) throw new UnauthorizedResponse("Please log in first");
        });

        app.post("/api/login", ctx -> {
            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            String username = String.valueOf(b.get("username")).trim();
            String loginKey = username.toLowerCase(Locale.ROOT);
            long now = System.currentTimeMillis();

            Long blockedTime = blockedUntil.get(loginKey);

            if (blockedTime != null) {
                if (now < blockedTime) {
                    ctx.status(429).json(Map.of(
                            "error", "Too many failed login attempts. Try again later."
                    ));
                    return;
                }

                loginAttempts.remove(loginKey);
                blockedUntil.remove(loginKey);

            }


            String password = String.valueOf(b.get("password"));

            List<Map<String, Object>> found = Database.query(
                    "SELECT username, password_hash, totp_secret, totp_enabled FROM admins WHERE username=?",
                    username
            );

            if (found.isEmpty()) {
                int attempts = loginAttempts.merge(loginKey, 1, Integer::sum);

                if (attempts >= MAX_LOGIN_ATTEMPTS) {
                    blockedUntil.put(loginKey, System.currentTimeMillis() + LOCKOUT_TIME);
                }

                ctx.status(401).json(Map.of("error", "Wrong username or password"));
                return;
            }

            String storedHash = String.valueOf(found.get(0).get("password_hash"));

            boolean validPassword;

            if (storedHash.startsWith("$argon2")) {

                Argon2Function argon2FromHash =
                        Argon2Function.getInstanceFromHash(storedHash);

                validPassword = Password.check(password, storedHash)
                        .with(argon2FromHash);


            } else {
                List<Map<String, Object>> legacy = Database.query(
                        "SELECT password_hash = SHA2(?,256) AS valid FROM admins WHERE username=?",
                        password, username
                );

                validPassword = !legacy.isEmpty()
                        && legacy.get(0).get("valid") instanceof Number n
                        && n.intValue() == 1;
                if (validPassword) {
                    String newHash = Password.hash(password).withArgon2().getResult();

                    Database.update(
                            "UPDATE admins SET password_hash=? WHERE username=?",
                            newHash, username
                    );
                }
            }

            if (!validPassword) {
                int attempts = loginAttempts.merge(loginKey, 1, Integer::sum);

                if (attempts >= MAX_LOGIN_ATTEMPTS) {
                    blockedUntil.put(loginKey, System.currentTimeMillis() + LOCKOUT_TIME);
                }

                ctx.status(401).json(Map.of("error", "Wrong username or password"));
                return;
            }

            loginAttempts.remove(loginKey);
            blockedUntil.remove(loginKey);


            ctx.sessionAttribute("admin", username);

            ctx.json(Map.of(
                    "message", "Welcome!",
                    "username", username
            ));

        });
        // ---------- 2FA SETUP ----------
        app.post("/api/2fa/setup", ctx -> {
            String username = ctx.sessionAttribute("admin");

            List<Map<String, Object>> result = Database.query(
                    "SELECT totp_secret, totp_enabled FROM admins WHERE username=?",
                    username
            );

            if (result.isEmpty()) {
                ctx.status(404).json(Map.of("error", "Admin not found"));
                return;
            }

            Map<String, Object> admin = result.get(0);

            boolean enabled = Boolean.TRUE.equals(admin.get("totp_enabled"));

            if (enabled) {
                ctx.status(409).json(Map.of(
                        "error", "Two-factor authentication is already enabled"
                ));
                return;
            }

            String secret = (String) admin.get("totp_secret");

            if (secret == null || secret.isBlank()) {
                secret = TwoFactor.generateSecret();

                Database.update(
                        "UPDATE admins SET totp_secret=? WHERE username=?",
                        secret, username
                );
            }

            String otpUrl = "otpauth://totp/FIXOPS:"
                    + username
                    + "?secret=" + secret
                    + "&issuer=FIXOPS&digits=6&period=30";

            ctx.json(Map.of(
                    "secret", secret,
                    "otpUrl", otpUrl
            ));
        });
        // ---------- 2FA VERIFY SETUP ----------
        app.post("/api/2fa/verify-setup", ctx -> {
            String username = ctx.sessionAttribute("admin");

            Map<String, Object> body = ctx.bodyAsClass(Map.class);
            String code = String.valueOf(body.get("code"));

            List<Map<String, Object>> result = Database.query(
                    "SELECT totp_secret, totp_enabled FROM admins WHERE username=?",
                    username
            );

            if (result.isEmpty()) {
                ctx.status(404).json(Map.of("error", "Admin not found"));
                return;
            }

            Map<String, Object> admin = result.get(0);

            if (Boolean.TRUE.equals(admin.get("totp_enabled"))) {
                ctx.status(409).json(Map.of("error", "2FA is already enabled"));
                return;
            }

            String secret = (String) admin.get("totp_secret");

            if (secret == null || !TwoFactor.verifyCode(secret, code)) {
                ctx.status(400).json(Map.of("error", "Invalid verification code"));
                return;
            }

            Database.update(
                    "UPDATE admins SET totp_enabled=TRUE WHERE username=?",
                    username
            );

            ctx.json(Map.of("message", "Two-factor authentication enabled"));
        });
        // ---------- CHECK LOGIN SESSION ----------
        app.get("/api/me", ctx -> {
            String user = ctx.sessionAttribute("admin");

            ctx.json(Map.of("username", user));
        });

        // ---------- LOGOUT ----------
        app.post("/api/logout", ctx -> {
            ctx.req().getSession().invalidate();
            ctx.json(Map.of("message", "Logged out successfully"));
        });

        // ---------- DASHBOARD ----------
        app.get("/api/dashboard", ctx -> {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("customers", Database.query("SELECT COUNT(*) c FROM customers").get(0).get("c"));
            d.put("repairs", Database.query("SELECT COUNT(*) c FROM repairs").get(0).get("c"));
            d.put("pending", Database.query("SELECT COUNT(*) c FROM repairs WHERE repair_status='Pending'").get(0).get("c"));
            d.put("inProgress", Database.query("SELECT COUNT(*) c FROM repairs WHERE repair_status='In Progress'").get(0).get("c"));
            d.put("completed", Database.query("SELECT COUNT(*) c FROM repairs WHERE repair_status='Completed'").get(0).get("c"));
            d.put("totalCost", Database.query("SELECT COALESCE(SUM(repair_cost),0) c FROM repairs").get(0).get("c"));
            d.put("recent", Database.query(
                    "SELECT r.repair_id, c.customer_name, r.device_type, r.repair_status, r.repair_cost " +
                            "FROM repairs r JOIN customers c ON r.customer_id=c.customer_id " +
                            "ORDER BY r.repair_id DESC LIMIT 5"));
            ctx.json(d);
        });

        // ---------- CUSTOMERS ----------
        app.get("/api/customers", ctx -> {
            String keyword = ctx.queryParamAsClass("search", String.class)
                    .getOrDefault("")
                    .trim();

            if (keyword.isEmpty()) {
                ctx.json(Database.query(
                        "SELECT * FROM customers ORDER BY customer_id"
                ));
                return;
            }

            if (keyword.matches("\\d+")) {
                ctx.json(Database.query(
                        "SELECT * FROM customers " +
                                "WHERE customer_id = ? " +
                                "OR (NOT EXISTS (" +
                                "SELECT 1 FROM customers WHERE customer_id = ?" +
                                ") AND phone = ?) " +
                                "ORDER BY customer_id",
                        Integer.parseInt(keyword),
                        Integer.parseInt(keyword),
                        keyword
                ));
            } else {
                ctx.json(Database.query(
                        "SELECT * FROM customers " +
                                "WHERE BINARY customer_name = BINARY ? OR address LIKE ? " +
                                "ORDER BY customer_id",
                        keyword,
                        "%" + keyword + "%"
                ));
            }
        });

        app.post("/api/customers", ctx -> {
            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            String name = Objects.toString(b.get("name"), "").trim();
            String phone = Objects.toString(b.get("phone"), "").trim();
            String address = Objects.toString(b.get("address"), "").trim();

            // Validate required fields
            if (name.isEmpty()) {
                ctx.status(400).json(Map.of("error", "Customer name is required"));
                return;
            }

            if (phone.isEmpty()) {
                ctx.status(400).json(Map.of("error", "Phone number is required"));
                return;
            }

            // Check duplicate phone number
            if (!Database.query(
                    "SELECT 1 FROM customers WHERE phone=?", phone
            ).isEmpty()) {
                ctx.status(409).json(Map.of(
                        "error", "Phone number already exists"
                ));
                return;
            }

            // Insert customer
            Database.update(
                    "INSERT INTO customers (customer_name, phone, address) VALUES (?,?,?)",
                    name, phone, address
            );

            ctx.status(201).json(Map.of("message", "Customer added"));
        });

        app.put("/api/customers/{id}", ctx -> {
            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            String name = Objects.toString(b.get("name"), "").trim();
            String phone = Objects.toString(b.get("phone"), "").trim();
            String address = Objects.toString(b.get("address"), "").trim();

            // Validate required fields
            if (name.isEmpty()) {
                ctx.status(400).json(Map.of("error", "Customer name is required"));
                return;
            }

            if (phone.isEmpty()) {
                ctx.status(400).json(Map.of("error", "Phone number is required"));
                return;
            }

            // Validate Customer ID
            int customerId;

            try {
                customerId = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Customer ID"));
                return;
            }

            // Check if customer exists
            if (Database.query(
                    "SELECT 1 FROM customers WHERE customer_id=?", customerId
            ).isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Customer ID " + customerId + " does not exist"
                ));
                return;
            }

            // Check duplicate phone number from another customer
            if (!Database.query(
                    "SELECT 1 FROM customers WHERE phone=? AND customer_id<>?",
                    phone, customerId
            ).isEmpty()) {
                ctx.status(409).json(Map.of(
                        "error", "Phone number already exists"
                ));
                return;
            }

            // Update customer
            Database.update(
                    "UPDATE customers SET customer_name=?, phone=?, address=? WHERE customer_id=?",
                    name, phone, address, customerId
            );

            ctx.json(Map.of("message", "Customer updated"));
        });


        app.delete("/api/customers/{id}", ctx -> {
            int id;

            try {
                id = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Customer ID"));
                return;
            }

            // Check if customer exists
            if (Database.query(
                    "SELECT 1 FROM customers WHERE customer_id=?", id
            ).isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Customer ID " + id + " does not exist"
                ));
                return;
            }

            // Check if customer still has repair records
            Object n = Database.query(
                    "SELECT COUNT(*) c FROM repairs WHERE customer_id=?", id
            ).get(0).get("c");

            if (((Number) n).intValue() > 0) {
                ctx.status(409).json(Map.of(
                        "error", "Cannot delete: customer still has repair records"
                ));
                return;
            }

            // Delete customer
            Database.update(
                    "DELETE FROM customers WHERE customer_id=?", id
            );

            ctx.json(Map.of("message", "Customer deleted"));
        });

        app.get("/api/customers/{id}/repairs", ctx ->
                ctx.json(Database.query("SELECT * FROM repairs WHERE customer_id=? ORDER BY repair_id DESC",
                        Integer.parseInt(ctx.pathParam("id")))));

        // ---------- REPAIRS ----------
        app.get("/api/repairs", ctx -> {
            String q = "%" + ctx.queryParamAsClass("search", String.class).getOrDefault("") + "%";
            ctx.json(Database.query(
                    "SELECT r.*, c.customer_name FROM repairs r JOIN customers c ON r.customer_id=c.customer_id " +
                            "WHERE CAST(r.repair_id AS CHAR) LIKE ? OR c.customer_name LIKE ? OR r.device_type LIKE ? " +
                            "ORDER BY r.repair_id DESC", q, q, q));
        });


        app.post("/api/repairs", ctx -> {
            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            // Get and validate customer ID
            int cid;

            try {
                cid = Integer.parseInt(
                        Objects.toString(b.get("customerId"), "").trim()
                );
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Please select a customer"));
                return;
            }

            if (Database.query(
                    "SELECT 1 FROM customers WHERE customer_id=?", cid
            ).isEmpty()) {
                ctx.status(400).json(Map.of(
                        "error", "Customer ID " + cid + " does not exist"
                ));
                return;
            }

            // Get form inputs
            String deviceType = Objects.toString(b.get("deviceType"), "").trim();
            String problem = Objects.toString(b.get("problem"), "").trim();
            String costText = Objects.toString(b.get("cost"), "").trim();

            // Validate device type
            if (deviceType.isEmpty()) {
                ctx.status(400).json(Map.of("error", "Device type is required"));
                return;
            }

            // Validate problem description
            if (problem.isEmpty()) {
                ctx.status(400).json(Map.of("error", "Problem description is required"));
                return;
            }

            // Validate repair cost
            BigDecimal cost;

            try {
                if (costText.isEmpty()) {
                    throw new NumberFormatException();
                }

                cost = new BigDecimal(costText);

                if (cost.compareTo(BigDecimal.ZERO) < 0) {
                    ctx.status(400).json(Map.of("error", "Repair cost cannot be negative"));
                    return;
                }

            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Please enter a valid repair cost"));
                return;
            }

            // Insert repair record
            Database.update(
                    "INSERT INTO repairs (customer_id, device_type, problem_description, repair_cost) VALUES (?,?,?,?)",
                    cid, deviceType, problem, cost
            );

            ctx.status(201).json(Map.of("message", "Repair added"));
        });



        app.put("/api/repairs/{id}/status", ctx -> {
            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            String status = Objects.toString(b.get("status"), "").trim();

            // Validate repair status
            List<String> validStatuses = Arrays.asList(
                    "Pending",
                    "In Progress",
                    "Completed"
            );

            if (!validStatuses.contains(status)) {
                ctx.status(400).json(Map.of(
                        "error", "Invalid repair status. Use Pending, In Progress, or Completed."
                ));
                return;
            }

            int repairId;

            try {
                repairId = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Repair ID"));
                return;
            }
            // Check if repair exists
            if (Database.query(
                    "SELECT 1 FROM repairs WHERE repair_id=?", repairId
            ).isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Repair ID " + repairId + " does not exist"
                ));
                return;
            }

            Database.update(
                    "UPDATE repairs SET repair_status=? WHERE repair_id=?",
                    status, repairId
            );

            ctx.json(Map.of("message", "Status updated"));
        });


        app.delete("/api/repairs/{id}", ctx -> {
            int id;

            try {
                id = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Repair ID"));
                return;
            }

            // Check if repair exists
            if (Database.query(
                    "SELECT 1 FROM repairs WHERE repair_id=?", id
            ).isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Repair ID " + id + " does not exist"
                ));
                return;
            }

            // Delete repair
            Database.update(
                    "DELETE FROM repairs WHERE repair_id=?", id
            );

            ctx.json(Map.of("message", "Repair deleted"));
        });
    }
}