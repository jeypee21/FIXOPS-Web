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
import java.util.UUID;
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


        int port = Integer.parseInt(
                System.getenv().getOrDefault("PORT", "8080")

        );
        Javalin app = Javalin.create(config -> {
            config.staticFiles.add("/public", Location.CLASSPATH);

            config.jetty.modifyServletContextHandler(handler ->
                    handler.setSessionHandler(sessionHandler)
            );

        }).start("0.0.0.0", port);

                                       // ---------- LOGIN ----------

        app.before("/api/*", ctx -> {
            String p = ctx.path();
            if (p.equals("/api/login")
                    || p.equals("/api/login/verify")
                    || p.equals("/api/logout")
                    || p.equals("/api/track")) return;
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

                            // Check 2FA only when it is enabled

            boolean is2FAEnabled = Boolean.TRUE.equals(found.get(0).get("totp_enabled"));

            if (is2FAEnabled) {
                ctx.req().getSession().removeAttribute("admin");
                ctx.sessionAttribute("pending2fa", username);
                ctx.json(Map.of("needsCode", true));
                return;
            }

            loginAttempts.remove(loginKey);
            blockedUntil.remove(loginKey);

            ctx.sessionAttribute("admin", username);
            logActivity(username, "LOGIN", "Admin logged in successfully");


            ctx.json(Map.of(
                    "message", "Welcome!",
                    "username", username
            ));

        });

                       // ---------- LOGIN 2FA VERIFICATION ----------
        app.post("/api/login/verify", ctx -> {

            String username = ctx.sessionAttribute("pending2fa");

            if (username == null) {
                ctx.status(401).json(Map.of(
                        "error", "Please log in again"
                ));
                return;
            }

            String loginKey = username.toLowerCase(Locale.ROOT);
            long now = System.currentTimeMillis();

            Long blockedTime = blockedUntil.get(loginKey);

            if (blockedTime != null && now < blockedTime) {
                ctx.status(429).json(Map.of(
                        "error", "Too many failed attempts. Try again later."
                ));
                return;
            }

            if (blockedTime != null) {
                blockedUntil.remove(loginKey);
                loginAttempts.remove(loginKey);
            }

            Map<String, Object> body = ctx.bodyAsClass(Map.class);
            String code = Objects.toString(body.get("code"), "").trim();

            List<Map<String, Object>> result = Database.query(
                    "SELECT totp_secret, totp_enabled FROM admins WHERE username=?",
                    username
            );

            if (result.isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Admin account not found"
                ));
                return;
            }

            if (!Boolean.TRUE.equals(result.get(0).get("totp_enabled"))) {
                ctx.status(401).json(Map.of(
                        "error", "Two-factor authentication unavailable"
                ));
                return;
            }

            String secret = Objects.toString(
                    result.get(0).get("totp_secret"), ""
            );

            if (!code.matches("\\d{6}")
                    || secret.isBlank()
                    || !TwoFactor.verifyCode(secret, code)) {

                int attempts = loginAttempts.merge(loginKey, 1, Integer::sum);

                if (attempts >= MAX_LOGIN_ATTEMPTS) {
                    blockedUntil.put(
                            loginKey,
                            System.currentTimeMillis() + LOCKOUT_TIME
                    );
                }

                ctx.status(401).json(Map.of(
                        "error", "Invalid authenticator code"
                ));
                return;
            }

            loginAttempts.remove(loginKey);
            blockedUntil.remove(loginKey);

            ctx.req().getSession().removeAttribute("pending2fa");
            ctx.sessionAttribute("admin", username);

            // LOG SUCCESSFUL 2FA LOGIN
            logActivity(username, "LOGIN", "Admin logged in successfully using 2FA");

            ctx.json(Map.of(
                    "message", "Welcome!",
                    "username", username
            ));
        });

                                // ---------- 2FA STATUS ----------
        app.get("/api/2fa/status", ctx -> {

            String username = ctx.sessionAttribute("admin");

            List<Map<String, Object>> result = Database.query(
                    "SELECT totp_enabled FROM admins WHERE username=?",
                    username
            );

            if (result.isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Admin account not found"
                ));
                return;
            }

            boolean enabled = Boolean.TRUE.equals(
                    result.get(0).get("totp_enabled")
            );

            ctx.json(Map.of(
                    "enabled", enabled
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
                ctx.status(404).json(Map.of(
                        "error", "Admin account not found"
                ));
                return;
            }

            if (Boolean.TRUE.equals(result.get(0).get("totp_enabled"))) {
                ctx.status(409).json(Map.of(
                        "error", "Two-factor authentication is already enabled"
                ));
                return;
            }

            String secret = Objects.toString(
                    result.get(0).get("totp_secret"), ""
            );

            if (secret.isBlank()) {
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
            String code = Objects.toString(body.get("code"), "").trim();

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

            String secret = Objects.toString(admin.get("totp_secret"), "");

            if (secret.isBlank()
                    || !code.matches("\\d{6}")
                    || !TwoFactor.verifyCode(secret, code)) {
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

            String username = ctx.sessionAttribute("admin");

            if (username != null) {
                logActivity(
                        username,
                        "LOGOUT",
                        "Admin logged out successfully"
                );
            }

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

            // LOG CUSTOMER ADDITION
            String admin = Objects.toString(ctx.sessionAttribute("admin"), "admin");

            logActivity(
                    admin,
                    "ADD CUSTOMER",
                    "Added customer: " + name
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

                    // LOG CUSTOMER UPDATE
                    String admin = Objects.toString(ctx.sessionAttribute("admin"), "admin");

                    logActivity(
                            admin,
                            "UPDATE CUSTOMER",
                            "Updated customer ID: " + customerId + " | Name: " + name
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

          // LOG CUSTOMER DELETION
            String admin = Objects.toString(ctx.sessionAttribute("admin"), "admin");

            logActivity(
                    admin,
                    "DELETE CUSTOMER",
                    "Deleted customer ID: " + id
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
                            "WHERE CAST(r.repair_id AS CHAR) LIKE ? " +
                            "OR c.customer_name LIKE ? " +
                            "OR r.device_type LIKE ? " +
                            "OR r.tracking_number LIKE ? " +
                            "ORDER BY r.repair_id DESC",
                    q, q, q, q
            ));
        });

        // ---------- PUBLIC REPAIR TRACKING ----------
        app.get("/api/track", ctx -> {

            String trackingNumber = Objects.toString(
                    ctx.queryParam("trackingNumber"), ""
            ).trim().toUpperCase(Locale.ROOT);

            if (trackingNumber.isEmpty()) {
                ctx.status(400).json(Map.of(
                        "error", "Please enter your tracking number"
                ));
                return;
            }

            List<Map<String, Object>> result = Database.query(
                    "SELECT tracking_number, device_type, problem_description, repair_status, repair_cost, repair_date " +
                            "FROM repairs WHERE tracking_number=?",
                    trackingNumber
            );

            if (result.isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Tracking number not found"
                ));
                return;
            }

            ctx.json(result.get(0));
        });


        // ---------- REPAIR MANAGEMENT ----------

                    // ADD NEW REPAIR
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

            // Check if customer exists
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

            // Generate unique tracking number
            String trackingNumber = "FX-" +
                    java.time.Year.now().getValue() + "-" +
                    UUID.randomUUID().toString()
                            .substring(0, 8)
                            .toUpperCase(Locale.ROOT);

            // Insert repair record
            Database.update(
                    "INSERT INTO repairs (customer_id, device_type, problem_description, repair_cost, tracking_number) VALUES (?,?,?,?,?)",
                    cid, deviceType, problem, cost, trackingNumber
            );

            // LOG REPAIR ADDITION
            String admin = Objects.toString(ctx.sessionAttribute("admin"), "admin");

            logActivity(
                    admin,
                    "ADD REPAIR",
                    "Added repair for customer ID: " + cid +
                            " | Device: " + deviceType +
                            " | Tracking Number: " + trackingNumber
            );

                // CREATE NEW REPAIR NOTIFICATION
            Database.update(
                    "INSERT INTO notifications (title, message, type) " +
                            "VALUES (?, ?, ?)",
                    "New Repair Added",
                    "A new " + deviceType +
                            " repair has been registered. Tracking Number: " + trackingNumber,
                    "repair"
            );

            ctx.status(201).json(Map.of(
                    "message", "Repair added",
                    "trackingNumber", trackingNumber
            ));

        });



        // UPDATE REPAIR STATUS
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

            // Update repair status
            Database.update(
                    "UPDATE repairs SET repair_status=? WHERE repair_id=?",
                    status, repairId
            );

            // LOG REPAIR STATUS UPDATE
            String admin = Objects.toString(ctx.sessionAttribute("admin"), "admin");

            logActivity(
                    admin,
                    "UPDATE REPAIR STATUS",
                    "Updated repair ID: " + repairId + " | New Status: " + status
            );

            ctx.json(Map.of("message", "Status updated"));
        });


        // DELETE REPAIR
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

            // LOG REPAIR DELETION
            String admin = Objects.toString(ctx.sessionAttribute("admin"), "admin");

            logActivity(
                    admin,
                    "DELETE REPAIR",
                    "Deleted repair ID: " + id
            );

            ctx.json(Map.of("message", "Repair deleted"));
        });

// ---------- BILLING & PAYMENT ----------

// GET ALL BILLING RECORDS
        app.get("/api/billing", ctx -> {

            String q = "%" + ctx.queryParamAsClass("search", String.class)
                    .getOrDefault("") + "%";

            ctx.json(Database.query(
                    "SELECT r.repair_id, r.tracking_number, " +
                            "c.customer_name, r.device_type, r.repair_cost, " +
                            "COALESCE(SUM(p.amount), 0) AS amount_paid, " +
                            "(r.repair_cost - COALESCE(SUM(p.amount), 0)) AS balance, " +
                            "CASE " +
                            "WHEN COALESCE(SUM(p.amount), 0) = 0 THEN 'Unpaid' " +
                            "WHEN COALESCE(SUM(p.amount), 0) < r.repair_cost THEN 'Partial' " +
                            "ELSE 'Paid' END AS payment_status " +
                            "FROM repairs r " +
                            "JOIN customers c ON r.customer_id = c.customer_id " +
                            "LEFT JOIN payments p ON r.repair_id = p.repair_id " +
                            "WHERE c.customer_name LIKE ? " +
                            "OR r.tracking_number LIKE ? " +
                            "OR r.device_type LIKE ? " +
                            "GROUP BY r.repair_id " +
                            "ORDER BY r.repair_id DESC",
                    q, q, q
            ));
        });


        // ---------- BILLING & PAYMENT ----------

                     // RECORD NEW PAYMENT
        app.post("/api/payments", ctx -> {

            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            // VALIDATE REPAIR ID
            int repairId;

            try {
                repairId = Integer.parseInt(
                        Objects.toString(b.get("repairId"), "").trim()
                );
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Repair ID"));
                return;
            }

            // VALIDATE PAYMENT AMOUNT
            BigDecimal amount;

            try {
                amount = new BigDecimal(
                        Objects.toString(b.get("amount"), "").trim()
                );

                if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                    ctx.status(400).json(Map.of(
                            "error", "Payment amount must be greater than zero"
                    ));
                    return;
                }

            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of(
                        "error", "Please enter a valid payment amount"
                ));
                return;
            }

            // VALIDATE PAYMENT METHOD
            String method = Objects.toString(
                    b.get("paymentMethod"), ""
            ).trim();

            List<String> validMethods = Arrays.asList(
                    "Cash",
                    "GCash",
                    "Bank Transfer"
            );

            if (!validMethods.contains(method)) {
                ctx.status(400).json(Map.of(
                        "error", "Invalid payment method"
                ));
                return;
            }

            // CHECK REPAIR RECORD
            List<Map<String, Object>> repairs = Database.query(
                    "SELECT repair_cost FROM repairs WHERE repair_id=?",
                    repairId
            );

            if (repairs.isEmpty()) {
                ctx.status(404).json(Map.of(
                        "error", "Repair record not found"
                ));
                return;
            }

            BigDecimal repairCost = new BigDecimal(
                    repairs.get(0).get("repair_cost").toString()
            );

            // CHECK EXISTING PAYMENTS
            List<Map<String, Object>> payments = Database.query(
                    "SELECT COALESCE(SUM(amount), 0) AS total_paid " +
                            "FROM payments WHERE repair_id=?",
                    repairId
            );

            BigDecimal totalPaid = new BigDecimal(
                    payments.get(0).get("total_paid").toString()
            );

            BigDecimal balance = repairCost.subtract(totalPaid);

            // VALIDATE REMAINING BALANCE
            if (amount.compareTo(balance) > 0) {
                ctx.status(400).json(Map.of(
                        "error", "Payment exceeds remaining balance",
                        "remainingBalance", balance
                ));
                return;
            }

            // INSERT PAYMENT
            Database.update(
                    "INSERT INTO payments (repair_id, amount, payment_method) " +
                            "VALUES (?, ?, ?)",
                    repairId, amount, method
            );

            // LOG PAYMENT ACTIVITY
            String admin = Objects.toString(
                    ctx.sessionAttribute("admin"), "admin"
            );

            logActivity(
                    admin,
                    "RECORD PAYMENT",
                    "Recorded payment for Repair ID: " + repairId +
                            " | Amount: " + amount +
                            " | Method: " + method
            );

                    // CREATE PAYMENT NOTIFICATION
            Database.update(
                    "INSERT INTO notifications (title, message, type) " +
                            "VALUES (?, ?, ?)",
                    "Payment Received",
                    "A payment of ₱" + amount +
                            " was recorded for Repair ID: " + repairId +
                            " via " + method + ".",
                    "payment"
            );

                      // SUCCESS RESPONSE
            ctx.status(201).json(Map.of(
                    "message", "Payment recorded successfully"
            ));

        });
                  // ---------- INVENTORY MANAGEMENT ----------

          // GET ALL INVENTORY ITEMS
        app.get("/api/inventory", ctx -> {
            String q = "%" + ctx.queryParamAsClass("search", String.class)
                    .getOrDefault("").trim() + "%";

            ctx.json(Database.query(
                    "SELECT * FROM inventory " +
                            "WHERE part_name LIKE ? OR category LIKE ? " +
                            "ORDER BY part_id DESC",
                    q, q
            ));
        });

               // ADD NEW INVENTORY PART
        // ---------- INVENTORY MANAGEMENT ----------

                  // ADD NEW INVENTORY PART
        app.post("/api/inventory", ctx -> {

            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            // GET PART DETAILS
            String partName = Objects.toString(b.get("partName"), "").trim();
            String category = Objects.toString(b.get("category"), "").trim();

            // VALIDATE REQUIRED FIELDS
            if (partName.isEmpty() || category.isEmpty()) {
                ctx.status(400).json(Map.of(
                        "error", "Part name and category are required"
                ));
                return;
            }

            // VALIDATE QUANTITY
            int quantity;

            try {
                quantity = Integer.parseInt(
                        Objects.toString(b.get("quantity"), "").trim()
                );

                if (quantity < 0) {
                    ctx.status(400).json(Map.of(
                            "error", "Quantity cannot be negative"
                    ));
                    return;
                }
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of(
                        "error", "Please enter a valid quantity"
                ));
                return;
            }

            // VALIDATE PRICES
            BigDecimal purchasePrice;
            BigDecimal sellingPrice;

            try {
                purchasePrice = new BigDecimal(
                        Objects.toString(b.get("purchasePrice"), "").trim()
                );

                sellingPrice = new BigDecimal(
                        Objects.toString(b.get("sellingPrice"), "").trim()
                );

                if (purchasePrice.compareTo(BigDecimal.ZERO) < 0 ||
                        sellingPrice.compareTo(BigDecimal.ZERO) < 0) {
                    ctx.status(400).json(Map.of(
                            "error", "Prices cannot be negative"
                    ));
                    return;
                }
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of(
                        "error", "Please enter valid prices"
                ));
                return;
            }

            // INSERT INVENTORY PART
            Database.update(
                    "INSERT INTO inventory " +
                            "(part_name, category, quantity, purchase_price, selling_price) " +
                            "VALUES (?, ?, ?, ?, ?)",
                    partName, category, quantity, purchasePrice, sellingPrice
            );

            // LOG INVENTORY ADDITION
            String admin = Objects.toString(
                    ctx.sessionAttribute("admin"), "admin"
            );

            logActivity(
                    admin,
                    "ADD INVENTORY",
                    "Added part: " + partName +
                            " | Category: " + category +
                            " | Quantity: " + quantity
            );

            // SUCCESS RESPONSE
            ctx.status(201).json(Map.of(
                    "message", "Inventory part added successfully"
            ));
        });


                      // UPDATE INVENTORY PART
        // ---------- UPDATE INVENTORY PART ----------

        app.put("/api/inventory/{id}", ctx -> {

            int id;

            // VALIDATE PART ID
            try {
                id = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Part ID"));
                return;
            }

            Map<String, Object> b = ctx.bodyAsClass(Map.class);

            String partName = Objects.toString(b.get("partName"), "").trim();
            String category = Objects.toString(b.get("category"), "").trim();

            // VALIDATE REQUIRED FIELDS
            if (partName.isEmpty() || category.isEmpty()) {
                ctx.status(400).json(Map.of(
                        "error", "Part name and category are required"
                ));
                return;
            }

            // VALIDATE QUANTITY
            int quantity;

            try {
                quantity = Integer.parseInt(
                        Objects.toString(b.get("quantity"), "").trim()
                );

                if (quantity < 0) {
                    ctx.status(400).json(Map.of("error", "Quantity cannot be negative"));
                    return;
                }
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid quantity"));
                return;
            }

            // VALIDATE PRICES
            BigDecimal purchasePrice;
            BigDecimal sellingPrice;

            try {
                purchasePrice = new BigDecimal(
                        Objects.toString(b.get("purchasePrice"), "").trim()
                );
                sellingPrice = new BigDecimal(
                        Objects.toString(b.get("sellingPrice"), "").trim()
                );

                if (purchasePrice.compareTo(BigDecimal.ZERO) < 0 ||
                        sellingPrice.compareTo(BigDecimal.ZERO) < 0) {
                    ctx.status(400).json(Map.of("error", "Prices cannot be negative"));
                    return;
                }
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid price"));
                return;
            }

            // UPDATE INVENTORY PART
            int updated = Database.update(
                    "UPDATE inventory SET part_name=?, category=?, quantity=?, " +
                            "purchase_price=?, selling_price=? WHERE part_id=?",
                    partName, category, quantity, purchasePrice, sellingPrice, id
            );

            // CHECK UPDATE RESULT
            if (updated == 0) {
                ctx.status(404).json(Map.of("error", "Inventory part not found"));
                return;
            }

            // LOG INVENTORY UPDATE
            String admin = Objects.toString(
                    ctx.sessionAttribute("admin"), "admin"
            );

            logActivity(
                    admin,
                    "UPDATE INVENTORY",
                    "Updated Part ID: " + id +
                            " | Part: " + partName +
                            " | Quantity: " + quantity
            );

                        // CHECK LOW STOCK
            List<Map<String, Object>> stockInfo = Database.query(
                    "SELECT min_stock FROM inventory WHERE part_id=?",
                    id
            );

            if (!stockInfo.isEmpty()) {

                int minStock = ((Number) stockInfo.get(0).get("min_stock")).intValue();

                if (quantity <= minStock) {

                    Database.update(
                            "INSERT INTO notifications (title, message, type) " +
                                    "VALUES (?, ?, ?)",
                            "Low Stock Alert",
                            partName + " is running low. Current quantity: " +
                                    quantity + " | Minimum stock: " + minStock,
                            "inventory"
                    );
                }
            }

                            // SUCCESS RESPONSE
            ctx.json(Map.of(
                    "message", "Inventory part updated successfully"
            ));

        });

               // ---------- INVENTORY MANAGEMENT ----------

        // DELETE INVENTORY PART
        app.delete("/api/inventory/{id}", ctx -> {

            int id;

            // VALIDATE PART ID
            try {
                id = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("error", "Invalid Part ID"));
                return;
            }

            // DELETE INVENTORY PART
            int deleted = Database.update(
                    "DELETE FROM inventory WHERE part_id=?",
                    id
            );

            // CHECK DELETE RESULT
            if (deleted == 0) {
                ctx.status(404).json(Map.of(
                        "error", "Inventory part not found"
                ));
                return;
            }

            // LOG INVENTORY DELETION
            String admin = Objects.toString(
                    ctx.sessionAttribute("admin"), "admin"
            );

            logActivity(
                    admin,
                    "DELETE INVENTORY",
                    "Deleted Inventory Part ID: " + id
            );

            // SUCCESS RESPONSE
            ctx.json(Map.of(
                    "message", "Inventory part deleted successfully"
            ));
        });

                // ---------- NOTIFICATIONS ----------

                   // GET NOTIFICATIONS
        app.get("/api/notifications", ctx -> {
            ctx.json(Database.query(
                    "SELECT * FROM notifications " +
                            "ORDER BY created_at DESC"
            ));
        });

                 // MARK NOTIFICATION AS READ
        app.put("/api/notifications/{id}/read", ctx -> {

            int id;

            try {
                id = Integer.parseInt(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of(
                        "error", "Invalid Notification ID"
                ));
                return;
            }

            int updated = Database.update(
                    "UPDATE notifications SET is_read=TRUE " +
                            "WHERE notification_id=?",
                    id
            );

            if (updated == 0) {
                ctx.status(404).json(Map.of(
                        "error", "Notification not found"
                ));
                return;
            }

            ctx.json(Map.of(
                    "message", "Notification marked as read"
            ));
        });

                           // CREATE NOTIFICATION
        app.post("/api/notifications", ctx -> {

            Map<String, Object> body = ctx.bodyAsClass(Map.class);

            String title = Objects.toString(body.get("title"), "").trim();
            String message = Objects.toString(body.get("message"), "").trim();
            String type = Objects.toString(body.get("type"), "info").trim();

            if (title.isEmpty() || message.isEmpty()) {
                ctx.status(400).json(Map.of(
                        "error", "Title and message are required"
                ));
                return;
            }

            Database.update(
                    "INSERT INTO notifications (title, message, type) " +
                            "VALUES (?, ?, ?)",
                    title,
                    message,
                    type
            );

            ctx.status(201).json(Map.of(
                    "message", "Notification created successfully"
            ));
        });

                      // ---------- ACTIVITY LOGS ----------

                              // GET ACTIVITY LOGS
        app.get("/api/activity-logs", ctx -> {
            ctx.json(Database.query(
                    "SELECT * FROM activity_logs ORDER BY created_at DESC"
            ));
        });
    }


                     // ---------- ACTIVITY LOGGER ----------

    private static void logActivity(
            String username,
            String action,
            String details
    ) {
        try {
            Database.update(
                    "INSERT INTO activity_logs " +
                            "(admin_username, action, details) VALUES (?, ?, ?)",
                    username,
                    action,
                    details
            );
        } catch (Exception e) {
            System.err.println("Activity log error: " + e.getMessage());
        }
    }
}
