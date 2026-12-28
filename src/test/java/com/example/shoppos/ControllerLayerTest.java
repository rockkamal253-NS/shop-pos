package com.example.shoppos;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Controllers talk to services, never directly to a repository (docs/architecture.md, "Layers and packages"). */
class ControllerLayerTest {

    private static final Pattern CONTROLLER = Pattern.compile("@(Rest)?Controller\\b");
    private static final Pattern REPOSITORY = Pattern.compile("\\w+Repository\\b");

    @Test
    void controllersDoNotUseRepositories() throws IOException {
        List<String> controllers = new ArrayList<>();
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                if (CONTROLLER.matcher(source).find()) {
                    controllers.add(file.getFileName().toString());
                    if (REPOSITORY.matcher(source).find()) {
                        offenders.add(file.getFileName().toString());
                    }
                }
            }
        }
        // Proves that the search really found the controllers.
        assertThat(controllers).contains("SaleController.java", "InventoryController.java", "PosController.java");
        assertThat(offenders).as("Controllers that use a repository: move that code into a service").isEmpty();
    }
}
