package station;

import java.awt.*;
import javax.swing.*;
import java.nio.file.*;
import java.sql.*;
import java.util.Arrays;

/** 云端模式连接专用业务库 campus_station_oo。密码仅从环境变量或输入框读取，不落盘且不拼入连接串。 */
final class CloudConfig {
    private static final String SCHEMA = "campus_station_oo";
    private final String prefix, options, user, password;
    private static String env(String name,String fallback) {
        String v=System.getenv("STATION_DB_"+name);
        return v==null || v.isBlank() ? fallback : v.strip();
    }
    private CloudConfig(String host,String port,String user,String password,boolean demo) {
        if (!host.matches("[a-zA-Z0-9.-]{1,253}") || !port.matches("[0-9]{1,5}") ||
                Integer.parseInt(port)<1 || Integer.parseInt(port)>65535 || user.isBlank() || password.isEmpty())
            throw new IllegalArgumentException("请核对主机、端口、用户和密码。");
        this.user=user;
        this.password=password;
        prefix="jdbc:mysql://"+host+":"+port+"/";
        String key=env("KEY","");
        String rsa="";
        if (demo && !key.isEmpty()) {
            if (!Files.isRegularFile(Path.of(key))) throw new IllegalArgumentException("找不到指定的服务器 RSA 公钥文件。");
            rsa="&serverRSAPublicKeyFile="+java.net.URLEncoder.encode(Path.of(key).toAbsolutePath().toString(),java.nio.charset.StandardCharsets.UTF_8);
        }
        options="?characterEncoding=UTF-8&connectionTimeZone=Asia%2FShanghai&connectTimeout=7000&socketTimeout=20000"
               +"&rewriteBatchedStatements=true&allowPublicKeyRetrieval=false&sslMode="+(demo?"PREFERRED":"VERIFY_IDENTITY")+rsa;
    }
    static CloudConfig fromEnvironment() {
        return new CloudConfig(env("HOST",""),env("PORT","3306"),env("USER",""),
                System.getenv().getOrDefault("STATION_DB_PASSWORD",""),env("DEMO","0").equals("1"));
    }
    static CloudConfig prompt() {
        JTextField host=new JTextField(env("HOST",""),36);
        JTextField port=new JTextField(env("PORT","3306"));
        JTextField user=new JTextField(env("USER",""));
        JPasswordField pwd=new JPasswordField();
        JCheckBox demo=new JCheckBox("教学网络兼容（允许服务端不启用 TLS）",env("DEMO","0").equals("1"));
        JPanel grid=new JPanel(new GridLayout(0,1,0,4));
        grid.add(new JLabel("MySQL 主机")); grid.add(host);
        grid.add(new JLabel("端口")); grid.add(port);
        grid.add(new JLabel("数据库用户")); grid.add(user);
        grid.add(new JLabel("数据库密码（仅本次有效）")); grid.add(pwd);
        grid.add(demo);
        grid.add(new JLabel("专用库 "+SCHEMA+" · 首次连接自动建表并初始化台账"));
        grid.add(new JLabel("若未启用 TLS，业务数据可能以明文传输。"));
        while (JOptionPane.showConfirmDialog(null,grid,"连接云端驿站",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION) {
            char[] secret=pwd.getPassword();
            try { return new CloudConfig(host.getText().strip(),port.getText().strip(),user.getText().strip(),new String(secret),demo.isSelected()); }
            catch (IllegalArgumentException e) { JOptionPane.showMessageDialog(null,e.getMessage()); }
            finally { Arrays.fill(secret,'\0'); pwd.setText(""); }
        }
        return null;
    }
    Db connect() throws SQLException {
        Db db=new Db(prefix+SCHEMA+options,user,password);
        try (Connection ignored=db.open()) { return db; }
        catch (SQLException e) {
            if (e.getErrorCode()!=1049) throw e;  // 只有数据库不存在才尝试创建
        }
        try (Connection c = new Db(prefix+options,user,password).open(); Statement stmt=c.createStatement()) {
            stmt.execute("CREATE DATABASE IF NOT EXISTS campus_station_oo CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        }
        return db;
    }
}
