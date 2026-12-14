package config;

import database.DBConnection;
import java.sql.Connection;

/**
 * Single entry point for JDBC connections used by the DAO layer. Credentials come from
 * WEB-INF/etc/config.json (+ config.local.json, outside Git), never from public files.
 */
public final class ConnectionFactory {

    private ConnectionFactory() {
    }

    public static Connection getConnection() {
        return DBConnection.openConnection();
    }
}
