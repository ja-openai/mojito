package com.box.l10n.mojito.test;

import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Opt-in native MySQL fixture. Creates and drops only its own random schema on loopback. */
public final class LocalMySqlTestDatabase implements AutoCloseable {
  private final String schema =
      "mojito_release_test_" + UUID.randomUUID().toString().replace("-", "");
  private final JdbcTemplate admin;
  private final DataSource dataSource;
  private boolean closed;

  public static LocalMySqlTestDatabase openIfEnabled() {
    return Boolean.getBoolean("mojito.test.localMysql") ? new LocalMySqlTestDatabase() : null;
  }

  private LocalMySqlTestDatabase() {
    int port = Integer.getInteger("mojito.test.localMysql.port", 3306);
    if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid local MySQL port");
    String user = System.getenv().getOrDefault("MOJITO_TEST_MYSQL_USER", "root");
    String password = System.getenv().getOrDefault("MOJITO_TEST_MYSQL_PASSWORD", "");
    String endpoint = "jdbc:mysql://127.0.0.1:" + port + "/";
    String options =
        "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
            + "&connectTimeout=5000&socketTimeout=30000";
    admin = new JdbcTemplate(new DriverManagerDataSource(endpoint + options, user, password));
    dataSource = new DriverManagerDataSource(endpoint + schema + options, user, password);
    admin.execute("create database `" + schema + "` character set utf8mb4");
  }

  public DataSource dataSource() {
    return dataSource;
  }

  @Override
  public void close() {
    if (!closed) {
      admin.execute("drop database `" + schema + "`");
      closed = true;
    }
  }
}
