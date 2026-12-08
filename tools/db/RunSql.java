// Applies .sql files through JDBC.
//
// The shadow-database scripts in this directory are plain psql inputs; hosts
// without a psql client (for example a portable PostgreSQL unpacked on Windows)
// can still apply them with the JDK and the PostgreSQL driver:
//
//   java tools/db/RunSql.java \
//     "$LOCALAPPDATA/Temp/qf-pg/tools/../postgresql-42.7.4.jar" \
//     jdbc:postgresql://127.0.0.1:55432/quantlink_fin_shadow postgres \
//     tools/db/schema-shadow.sql tests/seed/shadow-seed.sql
//
// Usage: java RunSql.java <driver-jar> <jdbc-url> <user> [password] <file.sql>...
//        (pass "-" as the password when the server trusts the connection)
//
// A file named with a leading "!create <db>" is not needed: when the database
// in the URL is missing, pass "create:<dbname>" as the first file argument and
// the database is created before the scripts run.
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public final class RunSql {
    private RunSql() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            System.err.println("usage: RunSql <driver-jar> <jdbc-url> <user> [password] <file.sql>...");
            System.exit(2);
        }
        Path driver = Path.of(args[0]);
        String url = args[1];
        String user = args[2];
        String password = "-".equals(args[3]) ? "" : args[3];
        List<Path> files = new ArrayList<>();
        String createDatabase = null;
        for (int i = 4; i < args.length; i++) {
            if (args[i].startsWith("create:")) {
                createDatabase = args[i].substring("create:".length());
            } else {
                files.add(Path.of(args[i]));
            }
        }

        // The driver is not on the class path of a single-file source launch, and
        // DriverManager only consults the caller's class loader: connect through
        // the driver instance instead of registering it globally.
        var loader = new java.net.URLClassLoader(
            new java.net.URL[]{driver.toUri().toURL()}, ClassLoader.getSystemClassLoader());
        java.sql.Driver jdbc = (java.sql.Driver) loader.loadClass("org.postgresql.Driver")
            .getDeclaredConstructor().newInstance();
        java.util.Properties properties = new java.util.Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);

        String adminUrl = createDatabase == null ? url
            : url.replaceFirst("/[^/?]+([?]|$)", "/postgres$1");
        if (createDatabase != null) {
            try (Connection admin = jdbc.connect(adminUrl, properties);
                 Statement statement = admin.createStatement()) {
                statement.execute("create database \"" + createDatabase.replace("\"", "")
                    + "\"");
                System.out.println("created database " + createDatabase);
            } catch (java.sql.SQLException ex) {
                if (!String.valueOf(ex.getMessage()).contains("already exists")) throw ex;
            }
        }
        try (Connection connection = jdbc.connect(url, properties)) {
            for (Path file : files) {
                String sql = Files.readString(file, StandardCharsets.UTF_8);
                try (Statement statement = connection.createStatement()) {
                    boolean resultSet = statement.execute(sql);
                    if (resultSet) {
                        try (java.sql.ResultSet rows = statement.getResultSet()) {
                            int columns = rows.getMetaData().getColumnCount();
                            while (rows.next()) {
                                StringBuilder line = new StringBuilder();
                                for (int c = 1; c <= columns; c++) {
                                    if (c > 1) line.append(" | ");
                                    line.append(rows.getString(c));
                                }
                                System.out.println(line);
                            }
                        }
                    }
                }
                System.out.println("applied " + file);
            }
        }
    }
}
