package com.selfblog.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class DotenvConfigTest {
    @Test
    void isolatedTestsSkipBothDotenvLocationsWithoutChangingProductionPrecedence(@TempDir Path root) throws IOException {
        Path working = Files.createDirectory(root.resolve("work"));
        Path home = Files.createDirectory(root.resolve("home"));
        Files.writeString(working.resolve(".env"), "DB_TYPE=sqlite\nADMIN_NICKNAME=站长\n");
        Files.writeString(home.resolve(".env"), "DB_TYPE=mysql\n");
        Properties system = new Properties();
        system.setProperty("user.dir", working.toString());
        system.setProperty("user.home", home.toString());
        system.setProperty("selfblog.test.skip-dotenv", "true");

        DotenvConfig.load(system);
        assertThat(system).doesNotContainKeys("DB_TYPE", "ADMIN_NICKNAME");
        system.setProperty("user.dir", root.toString());
        DotenvConfig.load(system);
        assertThat(system).doesNotContainKey("DB_TYPE");

        system.remove("selfblog.test.skip-dotenv");
        DotenvConfig.load(system);
        assertThat(system).containsEntry("DB_TYPE", "mysql");
        system.setProperty("user.dir", working.toString());
        system.remove("DB_TYPE");
        DotenvConfig.load(system);
        assertThat(system).containsEntry("DB_TYPE", "sqlite").containsEntry("ADMIN_NICKNAME", "站长");
    }
}
