import java.sql.DriverManager;
import org.shmyandeks.staff.security.PasswordConfig;

class SeedAccounts {
    public static void main(String[] args) throws Exception {
        var password = System.getenv("S12_ACCOUNT_PASSWORD");
        if (password == null || password.length() < 32) {
            throw new IllegalStateException("An ephemeral S12 password is required");
        }
        var encoder = new PasswordConfig().passwordEncoder();
        try (var db = DriverManager.getConnection(
                "jdbc:postgresql://db:5432/staff", "staff", System.getenv("DB_PASSWORD"))) {
            db.setAutoCommit(false);
            try (var query = db.createStatement(); var rows = query.executeQuery(
                    "SELECT (SELECT count(*) FROM app_user) + (SELECT count(*) FROM item) + (SELECT count(*) FROM loan)")) {
                rows.next();
                if (rows.getLong(1) != 0) {
                    throw new IllegalStateException("Refusing to seed a nonempty database");
                }
            }
            try (var insert = db.prepareStatement(
                    "INSERT INTO app_user (login, password_hash, role) VALUES (?, ?, ?)")) {
                for (var account : new String[][] {
                        {"s12-user", "USER"}, {"s12-staff", "STAFF"}}) {
                    insert.setString(1, account[0]);
                    insert.setString(2, encoder.encode(password));
                    insert.setString(3, account[1]);
                    insert.executeUpdate();
                    System.out.println("Prepared " + account[0] + " (" + account[1] + ")");
                }
            }
            db.commit();
        }
    }
}
