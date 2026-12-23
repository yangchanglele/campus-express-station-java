package station;

import java.awt.*;
import java.sql.SQLException;
import java.util.*;
import javax.swing.*;

/** 默认离线启动。云端连接失败时显式提示，防止悄悄写入另一套数据。 */
public final class Main {
    private Main() {}
    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        boolean cloud=Arrays.asList(args).contains("--cloud");
        boolean check=Arrays.asList(args).contains("--check");
        CloudConfig[] config=new CloudConfig[1];
        JWindow[] splash=new JWindow[1];
        if (!check) {
            SwingUtilities.invokeAndWait(()->{
                StationFrame.installTheme();
                if (cloud && System.getenv("STATION_DB_PASSWORD")==null) {
                    config[0]=CloudConfig.prompt();
                    if (config[0]==null) return;
                }
                JWindow progress=new JWindow();
                JLabel label=new JLabel(cloud ? "正在连接云端驿站…" : "正在打开本地驿站…",SwingConstants.CENTER);
                label.setFont(StationStyle.font(16,true));
                label.setForeground(StationStyle.FOREST);
                progress.add(label);
                JProgressBar bar=new JProgressBar(); bar.setIndeterminate(true);
                progress.add(bar,BorderLayout.SOUTH);
                progress.setSize(330,100); progress.setLocationRelativeTo(null); progress.setVisible(true);
                splash[0]=progress;
            });
            if (splash[0]==null) return;
        }
        try {
            Db db=cloud ? (config[0]!=null?config[0]:CloudConfig.fromEnvironment()).connect() : Db.local();
            Bootstrap.initialize(db,true);
            if (check) {
                try (var c=db.open(); var st=c.createStatement(); var rs=st.executeQuery("SELECT COUNT(*) FROM parcels")) {
                    rs.next();
                    System.out.println("OK  "+c.getMetaData().getDatabaseProductName()+"  "+rs.getInt(1)+" parcels");
                }
                return;
            }
            SwingUtilities.invokeLater(()-> {
                splash[0].dispose();
                new StationFrame(new StationService(db),cloud?"腾讯云 MySQL":"本地轻量库").setVisible(true);
            });
        } catch (Exception failure) {
            if (check) throw failure;
            String hint=cloud ? "请核实数据库账号、密码、网络和 TLS 设置。未切换到本地库。"
                              : "请确认当前目录可写，并关闭其他正在运行的本地驿站窗口。";
            if (failure instanceof SQLException sql) {
                hint+="\n数据库错误代码 "+sql.getErrorCode()+" / "+sql.getSQLState();
                if (sql.getErrorCode()==1045) hint+="\n请使用账号管理中的用户名，实例名称不能用于登录。";
            } else if (failure instanceof IllegalArgumentException) hint=failure.getMessage();
            final String message=hint;
            SwingUtilities.invokeAndWait(()->{
                splash[0].dispose();
                JOptionPane.showMessageDialog(null,message,"驿站启动失败",JOptionPane.ERROR_MESSAGE);
            });
        }
    }
}
