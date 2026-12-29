package com.example.shoppos;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Packages must not depend on each other in a circle (docs/architecture.md, "Layers and packages"). */
class PackageCircleTest {

    private static final Path ROOT = Path.of("src/main/java/com/example/shoppos");
    private static final Pattern USED_PACKAGE = Pattern.compile("com\\.example\\.shoppos\\.([a-z]\\w*)");

    /**
     * Left until the branches work, which changes how stock is stored: a new product records its first
     * stock, and deleting a product looks for its sales. Remove an entry when its use is gone.
     */
    private static final Map<String, Set<String>> KNOWN = Map.of("product", Set.of("inventory", "sale"));

    @Test
    void packagesDoNotDependOnEachOtherInACircle() throws IOException {
        Map<String, Set<String>> uses = readUses();
        // Proves that the search really found the packages, and that the known list is not out of date.
        assertThat(uses).containsKeys("common", "user", "sale", "web");
        KNOWN.forEach((from, to) -> assertThat(uses.get(from)).containsAll(to));
        KNOWN.forEach((from, to) -> uses.get(from).removeAll(to));

        assertThat(inACircle(uses)).as("Packages that use each other in a circle: %s", uses).isEmpty();
    }

    @Test
    void findsACircleOfThree() {
        Map<String, Set<String>> uses = new TreeMap<>(Map.of(
                "a", new TreeSet<>(List.of("b")), "b", new TreeSet<>(List.of("c")),
                "c", new TreeSet<>(List.of("a", "d")), "d", new TreeSet<>()));

        assertThat(inACircle(uses)).containsExactly("a", "b", "c");
    }

    private static Map<String, Set<String>> readUses() throws IOException {
        Map<String, Set<String>> uses = new TreeMap<>();
        try (Stream<Path> files = Files.walk(ROOT)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Path inside = ROOT.relativize(file);
                if (inside.getNameCount() == 1) {
                    continue; // the start class and the home and login pages stand above the packages
                }
                String own = inside.getName(0).toString();
                Set<String> used = uses.computeIfAbsent(own, k -> new TreeSet<>());
                Matcher m = USED_PACKAGE.matcher(Files.readString(file));
                while (m.find()) {
                    if (!m.group(1).equals(own)) {
                        used.add(m.group(1));
                    }
                }
            }
        }
        return uses;
    }

    /** Every package that reaches itself again by following what it uses. */
    private static Set<String> inACircle(Map<String, Set<String>> uses) {
        Set<String> found = new TreeSet<>();
        for (String start : uses.keySet()) {
            Set<String> reached = new TreeSet<>();
            follow(start, uses, reached);
            if (reached.contains(start)) {
                found.add(start);
            }
        }
        return found;
    }

    private static void follow(String from, Map<String, Set<String>> uses, Set<String> reached) {
        for (String next : uses.getOrDefault(from, Set.of())) {
            if (reached.add(next)) {
                follow(next, uses, reached);
            }
        }
    }
}
