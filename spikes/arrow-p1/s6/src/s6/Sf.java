package s6;

import java.io.Reader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Snowflake's connection, read from the PCT lanes' properties file ({@code tools/cloud-lane-credentials.sh snowflake}
 * writes it; {@code LEGENDLITE_PCT_CLOUD_PROPERTIES} names it), so no secret is on a command line, in the environment or
 * in a log: the key's password is read from the file here, and the key from the file it names.
 */
public final class Sf {

    /**
     * The scorecard's five columns (ArrowScorecardTest.generate's BENCH, P0) at {@code rows} rows, written for
     * Snowflake and generated in the query: no table is created. BIGINT and INTEGER are NUMBER(38,0) there.
     */
    public static String sql(long rows) {
        return "SELECT CAST(i AS BIGINT) AS ID, 'name' || i AS NAME,"
                + " CAST(CAST(i AS NUMBER(18,2)) / 7 AS NUMBER(18,2)) AS AMOUNT,"
                + " DATEADD(second, i % 86400, '2024-01-01 00:00:00'::TIMESTAMP_NTZ) AS TS,"
                + " CASE WHEN i % 10 = 0 THEN NULL ELSE CAST(i % 1000 AS INTEGER) END AS BUCKET"
                + " FROM (SELECT ROW_NUMBER() OVER (ORDER BY SEQ8()) - 1 AS i FROM TABLE(GENERATOR(ROWCOUNT => " + rows
                + "))) ORDER BY ID";
    }

    /** The two statements every session runs first: the result cache off, and a tag to find the queries by. */
    public static final String[] SESSION = {
        "ALTER SESSION SET USE_CACHED_RESULT = FALSE",
        "ALTER SESSION SET QUERY_TAG = 'legend-lite arrow-p1 S6'",
    };

    final Properties p = new Properties();

    public Sf() throws Exception {
        String file = System.getenv("LEGENDLITE_PCT_CLOUD_PROPERTIES");
        if (file == null) file = System.getProperty("user.home") + "/.legendlite/cloud-pct.properties";
        try (Reader r = Files.newBufferedReader(Path.of(file))) {
            p.load(r);
        }
    }

    String get(String k) {
        String v = p.getProperty(k);
        if (v == null) throw new IllegalStateException("the properties file has no " + k);
        return v;
    }

    /** The JDBC URL and its properties (user, key file, key password), as the PCT lane connects. */
    public String jdbcUrl() {
        return get("snowflake.url");
    }

    public Properties jdbcProperties() {
        Properties out = new Properties();
        for (String k : p.stringPropertyNames()) {
            if (k.startsWith("snowflake.property.")) out.setProperty(k.substring("snowflake.property.".length()), p.getProperty(k));
        }
        return out;
    }

    /** The account's full URL (the 8-thread route's retrieve config needs it). */
    public String accountUrl() {
        URI u = URI.create(get("snowflake.url").substring("jdbc:".length()));
        return "https://" + u.getHost();
    }

    /**
     * The ADBC driver's options for the same connection: key-pair (JWT) auth with the encrypted PKCS#8 key, which the
     * driver reads as a PEM block. The lane's file stores the key's base64 without its armour, so it is armoured here.
     */
    public Map<String, String> adbcOptions(boolean highPrecision) throws Exception {
        URI u = URI.create(get("snowflake.url").substring("jdbc:".length()));
        Map<String, String> q = new LinkedHashMap<>();
        for (String kv : u.getRawQuery().split("&")) {
            int eq = kv.indexOf('=');
            q.put(kv.substring(0, eq), kv.substring(eq + 1));
        }
        String key = Files.readString(Path.of(get("snowflake.property.private_key_file"))).strip();
        if (!key.startsWith("-----BEGIN")) {
            StringBuilder pem = new StringBuilder("-----BEGIN ENCRYPTED PRIVATE KEY-----\n");
            String b64 = key.replaceAll("\\s", "");
            for (int i = 0; i < b64.length(); i += 64) pem.append(b64, i, Math.min(b64.length(), i + 64)).append('\n');
            key = pem.append("-----END ENCRYPTED PRIVATE KEY-----\n").toString();
        }
        Map<String, String> o = new LinkedHashMap<>();
        o.put("username", get("snowflake.property.user"));
        o.put("adbc.snowflake.sql.account", get("snowflake.account"));
        o.put("adbc.snowflake.sql.uri.host", u.getHost());
        o.put("adbc.snowflake.sql.uri.protocol", "https");
        o.put("adbc.snowflake.sql.uri.port", "443");
        o.put("adbc.snowflake.sql.warehouse", q.get("warehouse"));
        o.put("adbc.snowflake.sql.db", q.get("db"));
        o.put("adbc.snowflake.sql.role", q.get("role"));
        o.put("adbc.snowflake.sql.auth_type", "auth_jwt");
        o.put("adbc.snowflake.sql.client_option.jwt_private_key_pkcs8_value", key);
        o.put("adbc.snowflake.sql.client_option.jwt_private_key_pkcs8_password",
                get("snowflake.property.private_key_file_pwd"));
        o.put("adbc.snowflake.sql.client_option.use_high_precision", Boolean.toString(highPrecision));
        return o;
    }
}
