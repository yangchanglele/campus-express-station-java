package station;

import java.sql.*;

/** 连接配置与业务解耦；每个事务单独取得连接，由调用方负责关闭。 */
final class Db {
    private final String url, user, password;
    Db(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }
    Connection open() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }
    static Db local() {
        return new Db("jdbc:h2:file:./data/station;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=10;LOCK_TIMEOUT=10000", "sa", "");
    }
}
