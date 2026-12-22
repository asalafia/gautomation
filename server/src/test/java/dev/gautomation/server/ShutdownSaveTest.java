package dev.gautomation.server;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ao desligar normalmente, o servidor grava um snapshot final. */
class ShutdownSaveTest {

    private static final String URL = "jdbc:h2:mem:shutdown-test;DB_CLOSE_DELAY=-1";

    @Test
    void savesWorldOnShutdown() throws Exception {
        ConfigurableApplicationContext ctx = new SpringApplicationBuilder(GautomationApplication.class).run(
                "--server.port=0",
                "--gautomation.data-dir=../data",
                "--gautomation.docs-dir=../docs",
                "--gautomation.save-every-seconds=0",
                "--spring.datasource.url=" + URL);
        Thread.sleep(200);
        ctx.close();

        try (Connection c = DriverManager.getConnection(URL, "sa", "");
             ResultSet rs = c.createStatement().executeQuery(
                     "SELECT reason, tick FROM world_snapshot ORDER BY id DESC LIMIT 1")) {
            assertTrue(rs.next(), "nenhum snapshot gravado");
            assertEquals("shutdown", rs.getString("reason"));
            assertTrue(rs.getLong("tick") > 0);
        }
    }
}
